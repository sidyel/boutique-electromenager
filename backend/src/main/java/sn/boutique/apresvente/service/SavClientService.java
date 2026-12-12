package sn.boutique.apresvente.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.apresvente.depot.DemandeSavDepot;
import sn.boutique.apresvente.dto.SavClient;
import sn.boutique.apresvente.modele.DemandeSav;
import sn.boutique.apresvente.modele.MotifSav;
import sn.boutique.apresvente.modele.ObjetSav;
import sn.boutique.apresvente.modele.StatutSav;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.media.ProprietesMedias;
import sn.boutique.media.StockageMedia;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Après-vente depuis « Mon compte » : le client choisit une commande livrée et un appareil, voit tout de suite si c'est
 * couvert ou payant, joint des photos (envoi signé direct vers le stockage, fichiers privés dans le dossier {@code sav}),
 * puis suit sa demande. Une demande n'est jamais ouverte sur la commande d'un autre : elle n'existe pas (404).
 */
@Service
@RequiredArgsConstructor
public class SavClientService {

    static final int PHOTOS_MAX = 10;
    /** Garde-fou contre l'envoi en rafale : demandes non closes d'un même compte. */
    static final int DEMANDES_ACTIVES_MAX = 5;
    private static final java.time.Duration DUREE_ADRESSE = java.time.Duration.ofMinutes(15);

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final DemandeSavDepot depot;
    private final GarantieService garantie;
    private final StockageMedia stockage;
    private final ProprietesMedias proprietes;
    private final AlerteAdminService alertes;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    /** Une demande d'après-vente vient d'être reçue : accusé de réception au client, alerte à l'équipe. */
    public record DemandeRecue(long demandeId) {
    }

    @Transactional(readOnly = true)
    public List<SavClient.CommandeEligible> commandes(long utilisateurId) {
        List<Long> ids = jdbc.sql("select id from commande where utilisateur_id = :u and statut = 'LIVREE' order by date_creation desc limit 20")
                .param("u", utilisateurId).query(Long.class).list();
        List<SavClient.CommandeEligible> resultat = new ArrayList<>();
        for (Long id : ids) {
            commandeDepot.findById(id).ifPresent(c -> resultat.add(new SavClient.CommandeEligible(c.getNumero(), c.getDateCreation(),
                    // type-ligne: produit
                    c.lignesProduit().stream().map(l -> new SavClient.Appareil(l.getId(), l.getNomProduit(), l.getLibelleVariante())).toList(),
                    // type-ligne: tous
                    c.getLignes().stream().anyMatch(l -> l.getType() == sn.boutique.commande.modele.TypeLigneCommande.PRESTATION))));
        }
        return resultat;
    }

    @Transactional(readOnly = true)
    public GarantieService.Couverture couverture(long utilisateurId, String numero, Long ligneId, ObjetSav objet) {
        return garantie.evaluer(commandeDe(utilisateurId, numero).getId(), ligneId, objet);
    }

    /** Signature d'envoi d'une photo : l'identifiant du fichier ne dépend que du compte et de la clé choisie par le navigateur. */
    public StockageMedia.SignatureEnvoi signerPhoto(long utilisateurId, UUID cle) {
        return stockage.signerEnvoiPhotoPrivee(idPublic(utilisateurId, cle), horloge.instant());
    }

    @Transactional
    public SavClient.Detail creer(long utilisateurId, SavClient.Creation requete) {
        Commande commande = commandeDe(utilisateurId, requete.commande());
        long actives = jdbc.sql("""
                        select count(*) from demande_sav s join commande c on c.id = s.commande_id
                         where c.utilisateur_id = :u and s.statut not in ('RESOLUE', 'REFUSEE')
                        """).param("u", utilisateurId).query(Long.class).single();
        if (actives >= DEMANDES_ACTIVES_MAX) {
            throw new ConflitException("TROP_DE_DEMANDES",
                    "Vous avez déjà " + DEMANDES_ACTIVES_MAX + " demandes en cours : attendez qu'elles soient traitées, ou appelez-nous.");
        }
        GarantieService.Couverture couverture = garantie.evaluer(commande.getId(), requete.ligneId(), requete.objet());
        LigneCommande ligne = null;
        if (requete.ligneId() != null) {
            // type-ligne: produit
            ligne = commande.lignesProduit().stream().filter(l -> l.getId().equals(requete.ligneId())).findFirst()
                    .orElseThrow(() -> new RegleMetierException("LIGNE_HORS_COMMANDE", "Cet appareil n'appartient pas à la commande."));
        }
        List<UUID> cles = requete.photos() == null ? List.of() : requete.photos().stream().distinct().toList();
        if (cles.size() > PHOTOS_MAX) {
            throw new RegleMetierException("TROP_DE_PHOTOS", PHOTOS_MAX + " photos au plus.");
        }
        List<String> identifiants = new ArrayList<>();
        for (UUID cle : cles) {
            String id = idPublic(utilisateurId, cle);
            stockage.lirePhotoPrivee(id).orElseThrow(() -> new ConflitException("PHOTO_ABSENTE",
                    "Une photo n'est pas arrivée : renvoyez-la avant d'envoyer la demande."));
            identifiants.add(id);
        }
        DemandeSav demande = new DemandeSav(commande, couverture.couverte() ? MotifSav.GARANTIE : MotifSav.DEFECTUEUX,
                requete.description().strip());
        demande.setLigneCommande(ligne);
        demande.setObjet(requete.objet());
        demande.setGarantie(couverture.garantie());
        demande.setGarantieJusquAu(couverture.jusquAu());
        demande.setPayante(couverture.payante());
        demande.setMontantEstime(couverture.montantEstime());
        demande.setPhotosPrivees(identifiants);
        demande.setCreeeParEquipe(false);
        demande.setDerniereActivite(horloge.instant());
        depot.saveAndFlush(demande);
        evenements.publishEvent(new DemandeRecue(demande.getId()));
        alertes.signaler("Nouvelle demande d'après-vente : commande " + commande.getNumero(),
                "%s (%s)%s. Ouvrez « Après-vente » dans l'administration.".formatted(requete.objet(),
                        couverture.garantie(), couverture.payante() ? ", intervention payante" : ""));
        return detail(utilisateurId, demande.getId());
    }

    @Transactional(readOnly = true)
    public List<SavClient.Ligne> lister(long utilisateurId) {
        return jdbc.sql("""
                        select s.id, c.numero, coalesce(l.nom_produit, ''), s.objet, s.statut, s.payante, s.date_creation, s.date_modification
                          from demande_sav s join commande c on c.id = s.commande_id
                          -- type-ligne: produit — une demande ne vise qu'un appareil
                          left join ligne_commande l on l.id = s.ligne_commande_id and l.type = 'PRODUIT'
                         where c.utilisateur_id = :u order by s.date_creation desc, s.id desc limit 50
                        """).param("u", utilisateurId)
                .query((rs, i) -> new SavClient.Ligne(rs.getLong(1), rs.getString(2), rs.getString(3), ObjetSav.valueOf(rs.getString(4)),
                        StatutSav.valueOf(rs.getString(5)), rs.getBoolean(6), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8).toInstant()))
                .list();
    }

    @Transactional(readOnly = true)
    public SavClient.Detail detail(long utilisateurId, long id) {
        DemandeSav d = depot.findById(id).filter(s -> s.getCommande().getUtilisateur() != null
                && s.getCommande().getUtilisateur().getId().equals(utilisateurId))
                .orElseThrow(() -> new RessourceIntrouvableException("Demande SAV", id));
        var passage = jdbc.sql("select date_rdv, creneau from rendez_vous where demande_sav_id = :d and statut = 'PREVU'")
                .param("d", id).query((rs, i) -> new SavClient.Passage(rs.getDate(1).toLocalDate(), rs.getString(2))).optional().orElse(null);
        Instant expiration = horloge.instant().plus(DUREE_ADRESSE);
        List<String> photos = d.getPhotosPrivees().stream()
                .map(p -> stockage.lirePhotoPrivee(p).map(m -> stockage.urlPhotoPrivee(m, expiration)).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
        var messages = d.getMessages().stream().filter(m -> !m.isNoteInterne())
                .map(m -> new SavClient.Message(m.isDeLaBoutique() ? "Équipe" : "Vous", m.isDeLaBoutique(), m.getContenu(), m.getDateCreation()))
                .toList();
        LigneCommande l = d.getLigneCommande();
        return new SavClient.Detail(d.getId(), d.getCommande().getNumero(), l == null ? null : l.getNomProduit(), d.getObjet(),
                d.getStatut(), d.getDescription(), d.getGarantie(), d.getGarantieJusquAu(), d.isPayante(), d.getMontantEstime(),
                d.getMotifRefus(), passage, messages, photos, d.getDateCreation());
    }

    private Commande commandeDe(long utilisateurId, String numero) {
        return commandeDepot.findByNumero(numero).filter(c -> c.getUtilisateur() != null && c.getUtilisateur().getId().equals(utilisateurId))
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
    }

    private String idPublic(long utilisateurId, UUID cle) {
        return proprietes.dossierRacine() + "/sav/" + utilisateurId + "/" + cle;
    }
}
