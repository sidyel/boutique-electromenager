package sn.boutique.devis;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.modele.AdresseLivraison;
import sn.boutique.commande.modele.AttributionMarketing;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.NumeroCommande;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.commande.dto.CreationCommandeRequete.AttributionRequete;
import sn.boutique.commande.service.CommandeService;
import sn.boutique.commande.service.FabriqueAttribution;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.installation.depot.SupplementDepot;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.consentement.ConsentementService;
import sn.boutique.noyau.consentement.ConsentementService.Finalite;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.stock.service.StockService;
import tools.jackson.databind.ObjectMapper;

/**
 * Le client devant son devis : lecture par le lien signé, acceptation (qui crée la commande) et refus. Un devis accepté
 * devient une commande aux lignes figées, en attente de l'acompte ; le stock manquant alerte l'équipe sans rien bloquer.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AcceptationDevisService {

    private static final String AUTEUR = "client";
    private static final JournalAdministration.Acteur CLIENT = new JournalAdministration.Acteur(null, "client", "CLIENT");

    public record Acceptation(@NotBlank @Size(max = 120) String nom,
                              @AssertTrue(message = "Cochez la case pour accepter le devis.") boolean accepte,
                              @Valid AttributionRequete attribution) {
    }

    public record Refus(@Size(max = 500) String motif) {
    }

    /** Ce que voit le client : ni lien interne, ni autres versions, ni coordonnées d'autrui. */
    public record VueClient(String numero, String objet, String nom, String statut, boolean remplace, List<DevisService.Ligne> lignes,
                            long remise, long total, int acomptePourcent, long acompte, LocalDate valableJusqua,
                            String conditions, boolean peutRepondre, String signataire, String commandeNumero) {
    }

    private final DevisService devis;
    private final LienDevis liens;
    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final ZoneLivraisonDepot zones;
    private final VarianteProduitDepot variantes;
    private final PrestationDepot prestations;
    private final SupplementDepot supplements;
    private final StockService stock;
    private final RendezVousService rendezVous;
    private final AlerteAdminService alertes;
    private final ApplicationEventPublisher evenements;
    private final JournalAdministration journal;
    private final FabriqueAttribution attributions;
    private final ConsentementService consentement;
    private final ObjectMapper json;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public VueClient voir(String jeton) {
        return vue(lisible(liens.devisDe(jeton)));
    }

    @Transactional(readOnly = true)
    public byte[] pdf(String jeton) {
        return devis.pdf(lisible(liens.devisDe(jeton)).id());
    }

    @Transactional
    public VueClient accepter(String jeton, Acceptation a, String adresseIp, String agent) {
        long id = liens.devisDe(jeton);
        DevisService.Etat etat = devis.verrouiller(id);
        // Un second clic ne crée pas une seconde commande
        if ("ACCEPTE".equals(etat.statut())) {
            return vue(devis.fiche(id));
        }
        exigerReponsePossible(etat);
        String commande = creerCommande(devis.fiche(id), a, adresseIp, agent);
        jdbc.sql("""
                        update devis set statut = 'ACCEPTE', repondu_le = :m, signataire = :s, adresse_ip_reponse = :ip,
                               consentement_publicitaire = (select consentement_publicitaire from commande where numero = :n),
                               commande_id = (select id from commande where numero = :n),
                               date_modification = :m, version = version + 1
                         where id = :id
                        """)
                .param("m", maintenant()).param("s", a.nom().strip()).param("ip", adresseIp)
                .param("n", commande).param("id", id).update();
        devis.statutDemande(etat.demandeId(), "ACCEPTEE");
        reprendreVisitePayee(etat.demandeId(), commande);
        journal.enregistrerPour(CLIENT, "DEVIS_ACCEPTE", "Devis", id, "signé par " + a.nom().strip());
        alertes.signaler("Devis accepté : " + etat.numero(),
                "Le client a accepté le devis %s. Commande %s créée, en attente de l'acompte.".formatted(etat.numero(), commande));
        return vue(devis.fiche(id));
    }

    @Transactional
    public VueClient refuser(String jeton, Refus refus, String adresseIp) {
        long id = liens.devisDe(jeton);
        DevisService.Etat etat = devis.verrouiller(id);
        if ("REFUSE".equals(etat.statut())) {
            return vue(devis.fiche(id));
        }
        exigerReponsePossible(etat);
        String motif = refus == null || refus.motif() == null || refus.motif().isBlank() ? null : refus.motif().strip();
        jdbc.sql("""
                        update devis set statut = 'REFUSE', repondu_le = :m, motif_refus = :motif, adresse_ip_reponse = :ip,
                               date_modification = :m, version = version + 1
                         where id = :id
                        """)
                .param("m", maintenant()).param("motif", motif).param("ip", adresseIp).param("id", id).update();
        devis.statutDemande(etat.demandeId(), "REFUSEE");
        journal.enregistrerPour(CLIENT, "DEVIS_REFUSE", "Devis", id, motif == null ? "sans motif" : motif);
        return vue(devis.fiche(id));
    }

    /**
     * Origine de la commande : celle de la demande de devis (l'identifiant de clic y a été noté), complétée par la
     * visite d'acceptation. Le consentement donné à l'une des deux suffit, sauf refus exprimé à l'acceptation.
     */
    private AttributionMarketing origineDe(long devisId, Acceptation a, String adresseIp, String agent) {
        AttributionMarketing ici = attributions.construire(a.attribution(), adresseIp, agent);
        AttributionMarketing demande = jdbc.sql("""
                        select d.origine::text from devis v join demande_devis d on d.id = v.demande_id
                         where v.id = :id and d.origine is not null
                        """)
                .param("id", devisId).query(String.class).optional()
                .map(texte -> json.readValue(texte, AttributionMarketing.class))
                .orElse(null);
        if (demande == null) {
            return ici;
        }
        boolean accord = !consentement.refusExprime(Finalite.MESURE_PUBLICITAIRE)
                && (ici.isConsentementPublicitaire() || demande.isConsentementPublicitaire());
        demande.setConsentementPublicitaire(accord);
        demande.setAdresseIp(ici.getAdresseIp());
        demande.setUserAgent(ici.getUserAgent());
        demande.setGclid(accord ? premier(demande.getGclid(), ici.getGclid()) : null);
        demande.setGbraid(accord ? premier(demande.getGbraid(), ici.getGbraid()) : null);
        demande.setWbraid(accord ? premier(demande.getWbraid(), ici.getWbraid()) : null);
        demande.setFbclid(accord ? premier(demande.getFbclid(), ici.getFbclid()) : null);
        demande.setFbp(accord ? premier(ici.getFbp(), demande.getFbp()) : null);
        demande.setFbc(accord ? premier(ici.getFbc(), demande.getFbc()) : null);
        return demande;
    }

    private static String premier(String a, String b) {
        return a != null ? a : b;
    }

    private void exigerReponsePossible(DevisService.Etat etat) {
        if (etat.remplace()) {
            throw new ConflitException("DEVIS_REMPLACE", "Ce devis a été remplacé par une version plus récente.");
        }
        if ("BROUILLON".equals(etat.statut())) {
            throw new RessourceIntrouvableException("Devis", "lien");
        }
        if (!"ENVOYE".equals(etat.statut())) {
            throw new ConflitException("STATUT_INVALIDE", "Ce devis ne peut plus recevoir de réponse.");
        }
        if (etat.valableJusqua().isBefore(devis.aujourdhui())) {
            throw expire();
        }
    }

    /** Un brouillon n'existe pas pour le client ; passé sa validité, un devis non accepté ne se consulte plus. */
    private DevisService.Vue lisible(long id) {
        DevisService.Vue v = devis.fiche(id);
        if ("BROUILLON".equals(v.statut())) {
            throw new RessourceIntrouvableException("Devis", "lien");
        }
        if (!"ACCEPTE".equals(v.statut()) && v.valableJusqua().isBefore(devis.aujourdhui())) {
            throw expire();
        }
        return v;
    }

    private static ConflitException expire() {
        return new ConflitException("DEVIS_EXPIRE", "Ce devis a expiré. Contactez-nous pour en recevoir un nouveau.");
    }

    private VueClient vue(DevisService.Vue v) {
        return new VueClient(v.numero(), v.objet(), v.nom(), v.statut(), v.remplace(), v.lignes(), v.remise(), v.total(),
                v.acomptePourcent(), v.acompte(), v.valableJusqua(), v.conditions(),
                "ENVOYE".equals(v.statut()) && !v.remplace() && !v.valableJusqua().isBefore(devis.aujourdhui()),
                v.signataire(), v.commandeNumero());
    }

    private String creerCommande(DevisService.Vue v, Acceptation a, String adresseIp, String agent) {
        int annee = horloge.instant().atZone(sn.boutique.installation.modele.Creneau.DAKAR).getYear();
        Commande commande = new Commande(NumeroCommande.formater(annee, commandeDepot.prochaineValeurNumero()), v.email(),
                v.telephone(), ModeLivraison.DOMICILE, ModePaiement.SUR_DEVIS);
        commande.setNomClient(v.nom());
        commande.setZoneLivraison(zones.findById(v.zoneId()).orElseThrow());
        commande.setAdresseLivraison(new AdresseLivraison(v.nom(), v.telephone(), v.ville(), v.quartier(), v.adresse(), null));
        AttributionMarketing attribution = origineDe(v.id(), a, adresseIp, agent);
        commande.setAttribution(attribution);
        String jetonSuivi = commande.renouvelerJetonSuivi();
        int tauxBp = jdbc.sql("select case when regime_tva = 'ASSUJETTI' then taux_tva_bp else 0 end from devis where id = :id")
                .param("id", v.id()).query(Integer.class).single();
        for (DevisService.Ligne l : v.lignes()) {
            LigneCommande ligne;
            if (l.type() == TypeLigneCommande.PRODUIT) {
                ligne = commande.ajouterLigne(variantes.findById(l.varianteId()).orElseThrow(), null, l.quantite());
                ligne.figerDepuisDevis(l.designation(), l.libelleVariante(), l.prixUnitaire());
            } else {
                ligne = commande.ajouterLigneService(l.type(), null, l.code(), l.designation(), l.prixUnitaire(), l.quantite());
                if (l.prestationId() != null) {
                    ligne.setPrestation(prestations.findById(l.prestationId()).orElseThrow());
                }
                if (l.supplementId() != null) {
                    ligne.setSupplement(supplements.findById(l.supplementId()).orElseThrow());
                }
            }
            ligne.figerTauxTva(tauxBp);
        }
        commande.setRemise(v.remise());
        commande.recalculerTotaux();
        // Sans échéance : un devis accepté ne s'annule pas tout seul, la confirmation vient avec l'acompte
        commande.initialiserStatut(StatutCommande.EN_ATTENTE_CONFIRMATION, AUTEUR,
                "Devis " + v.numero() + " accepté, en attente de l'acompte");
        commandeDepot.saveAndFlush(commande);

        List<LigneCommande> manquantes = stock.reserverCeQuiPeutLEtre(commande);
        if (!manquantes.isEmpty()) {
            alertes.signaler("Stock insuffisant pour la commande " + commande.getNumero(),
                    "Devis %s accepté, à réapprovisionner puis réserver : %s.".formatted(v.numero(), manquantes.stream()
                            .map(l -> l.getQuantite() + " × " + l.getSku()).collect(Collectors.joining(", "))));
        }
        if (v.lignes().stream().anyMatch(l -> l.type() == TypeLigneCommande.PRESTATION)) {
            rendezVous.creer(commande.getId(), v.zoneId(), v.dureeCreneaux());
        }
        evenements.publishEvent(new CommandeService.CommandeCreee(commande.getId(), jetonSuivi));
        log.info("Commande {} créée depuis le devis {} ({} FCFA)", commande.getNumero(), v.numero(), commande.getTotal());
        return commande.getNumero();
    }

    /** Visite payante et déductible déjà réglée : elle compte comme un premier versement sur la commande. */
    private void reprendreVisitePayee(Long demandeId, String numero) {
        if (demandeId == null) {
            return;
        }
        jdbc.sql("""
                        insert into reglement_commande (commande_id, nature, montant, moyen, reference, auteur_nom, date_reglement)
                        select c.id, 'VISITE', v.prix, v.moyen, v.reference, 'visite technique', v.regle_le
                          from visite_technique v, commande c
                         where v.demande_id = :d and v.deductible and v.prix > 0 and v.regle_le is not null and c.numero = :n
                        """)
                .param("d", demandeId).param("n", numero).update();
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
