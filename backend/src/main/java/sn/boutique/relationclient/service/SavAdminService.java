package sn.boutique.relationclient.service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.apresvente.depot.DemandeSavDepot;
import sn.boutique.apresvente.modele.DemandeSav;
import sn.boutique.apresvente.modele.MotifSav;
import sn.boutique.apresvente.modele.StatutSav;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.media.EnvoiImages;
import sn.boutique.media.EnvoiImages.ImageEnvoyee;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.media.UsageImage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.relationclient.dto.RelationClient.CommandeSav;
import sn.boutique.relationclient.dto.RelationClient.LigneSav;
import sn.boutique.relationclient.dto.RelationClient.MessageSavAdmin;
import sn.boutique.relationclient.dto.RelationClient.PhotoSav;
import sn.boutique.relationclient.dto.RelationClient.SavDetail;
import sn.boutique.relationclient.dto.RelationClient.SavLigne;

/**
 * Demandes d'après-vente dans le back-office (6f-3) : liste, fiche avec le fil de messages (notes internes comprises),
 * changement de statut, réponses, photos, et création d'une demande <strong>au nom d'un client</strong> (appel, WhatsApp)
 * rattachée à sa commande. Verrou de version sur la demande.
 * <p>
 * La première réponse visible de l'équipe fait passer une demande « OUVERTE » à « EN_COURS ». Chaque réponse visible prévient
 * le client (e-mail s'il en a donné un, sinon message au téléphone) ; une note interne ne sort jamais.
 */
@Service
@RequiredArgsConstructor
public class SavAdminService {

    private static final int TAILLE_MAX = 100;
    private static final int PHOTOS_MAX = 10;
    /** Une demande n'a de sens que pour une commande expédiée ou livrée. */
    private static final Set<StatutCommande> COMMANDES_ADMISES = EnumSet.of(StatutCommande.EXPEDIEE, StatutCommande.LIVREE);
    private static final Set<StatutSav> CLOS = EnumSet.of(StatutSav.RESOLUE, StatutSav.REFUSEE);

    public record Resultat(SavDetail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final DemandeSavDepot depot;
    private final CommandeDepot commandeDepot;
    private final UtilisateurDepot utilisateurDepot;
    private final JdbcClient jdbc;
    private final EnvoiImages envoiImages;
    private final Clock horloge;
    private final ApplicationEventPublisher evenements;

    /** {@code statut} : ACTIVES (par défaut : ni résolue ni refusée), TOUS, ou un statut précis. */
    @Transactional(readOnly = true)
    public PageReponse<SavLigne> lister(String statut, String q, int page, int taille) {
        if (taille < 1 || taille > TAILLE_MAX || page < 1) {
            throw new ParametreInvalideException("page", "Page ou taille hors limites.");
        }
        String filtre = statut == null || statut.isBlank() ? "ACTIVES" : statut;
        String condition = switch (filtre) {
            case "ACTIVES" -> " and s.statut not in ('RESOLUE', 'REFUSEE')";
            case "TOUS" -> "";
            default -> {
                statutValide(filtre);
                yield " and s.statut = :statut";
            }
        };
        boolean recherche = q != null && !q.isBlank();
        if (recherche) {
            condition += " and unaccent(lower(concat_ws(' ', c.numero, c.nom_client, c.email_client, c.telephone_client)))"
                    + " like unaccent(:motif) escape '\\'";
        }
        String motif = recherche ? "%" + q.strip().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" : null;
        String base = " from demande_sav s join commande c on c.id = s.commande_id where true" + condition;
        JdbcClient.StatementSpec comptage = jdbc.sql("select count(*)" + base);
        JdbcClient.StatementSpec liste = jdbc.sql("""
                select s.id, c.numero, c.nom_client, s.motif, s.statut, s.creee_par_equipe, s.date_creation, s.date_modification,
                       (select count(*) from message_sav m where m.demande_id = s.id) as nb
                """ + base + " order by (s.statut in ('RESOLUE', 'REFUSEE')) asc, s.date_creation asc, s.id asc limit :taille offset :decalage")
                .param("taille", taille).param("decalage", (long) (page - 1) * taille);
        if (!filtre.equals("ACTIVES") && !filtre.equals("TOUS")) {
            comptage = comptage.param("statut", filtre);
            liste = liste.param("statut", filtre);
        }
        if (recherche) {
            comptage = comptage.param("motif", motif);
            liste = liste.param("motif", motif);
        }
        long total = comptage.query(Long.class).single();
        List<SavLigne> elements = liste.query((rs, i) -> new SavLigne(rs.getLong("id"), rs.getString("numero"),
                rs.getString("nom_client"), MotifSav.valueOf(rs.getString("motif")), StatutSav.valueOf(rs.getString("statut")),
                rs.getLong("nb"), rs.getBoolean("creee_par_equipe"), rs.getTimestamp("date_creation").toInstant(),
                rs.getTimestamp("date_modification").toInstant())).list();
        return PageReponse.de(elements, page, taille, total);
    }

    @Transactional(readOnly = true)
    public SavDetail lire(Long id) {
        return detail(trouver(id));
    }

    @Transactional
    public SavDetail creer(Long commandeId, Long ligneId, MotifSav motif, String description) {
        Commande commande = commandeDepot.findById(commandeId)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", String.valueOf(commandeId)));
        if (!COMMANDES_ADMISES.contains(commande.getStatut())) {
            throw new RegleMetierException("COMMANDE_NON_EXPEDIEE",
                    "Une demande d'après-vente se crée sur une commande expédiée ou livrée (celle-ci est « " + commande.getStatut() + " »).");
        }
        LigneCommande ligne = null;
        if (ligneId != null) {
            // type-ligne: produit — une demande d'après-vente de produit ne vise pas une prestation
            ligne = commande.lignesProduit().stream().filter(l -> l.getId().equals(ligneId)).findFirst()
                    .orElseThrow(() -> new RegleMetierException("LIGNE_HORS_COMMANDE", "Cette ligne n'appartient pas à la commande."));
        }
        DemandeSav demande = new DemandeSav(commande, motif, description.strip());
        demande.setLigneCommande(ligne);
        demande.setCreeeParEquipe(true);
        Utilisateur acteur = acteur();
        demande.ajouterMessage(acteur, nomActeur(acteur), true, true,
                "Demande saisie par l'équipe au nom du client (appel ou message reçu).");
        depot.saveAndFlush(demande);
        return detail(demande);
    }

    @Transactional
    public Resultat ajouterMessage(Long id, long version, String contenu, boolean noteInterne) {
        DemandeSav d = verrouiller(id, version);
        Map<String, Object> avant = instantane(d);
        Utilisateur acteur = acteur();
        d.ajouterMessage(acteur, nomActeur(acteur), true, noteInterne, contenu.strip());
        if (!noteInterne && d.getStatut() == StatutSav.OUVERTE) {
            d.setStatut(StatutSav.EN_COURS);
        }
        Resultat resultat = enregistrer(d, avant);
        if (!noteInterne) {
            // Après la validation seulement : si la transaction est annulée, le client ne reçoit rien
            evenements.publishEvent(new NotificationsSav.ReponseSavPubliee(d.getId(), contenu.strip()));
        }
        return resultat;
    }

    @Transactional
    public Resultat changerStatut(Long id, long version, StatutSav statut) {
        DemandeSav d = verrouiller(id, version);
        if (d.getStatut() == statut) {
            throw new ConflitException("STATUT_INCHANGE", "La demande a déjà ce statut.");
        }
        Map<String, Object> avant = instantane(d);
        d.setStatut(statut);
        return enregistrer(d, avant);
    }

    /** Photo ajoutée à la demande (10 au plus). Si l'enregistrement échoue, l'image envoyée est supprimée. */
    @Transactional
    public PhotoSav ajouterPhoto(Long id, MultipartFile fichier) {
        DemandeSav d = trouver(id);
        if (d.getPhotos().size() >= PHOTOS_MAX) {
            throw new RegleMetierException("PHOTOS_MAX", PHOTOS_MAX + " photos au plus par demande.");
        }
        ImageEnvoyee image = envoiImages.envoyer(fichier, UsageImage.SAV, "sav");
        try {
            List<String> photos = new ArrayList<>(d.getPhotos());
            photos.add(image.url());
            d.setPhotos(photos);
            List<String> identifiants = new ArrayList<>(identifiantsPhotos(d));
            identifiants.add(image.idPublic());
            d.setPhotosIdPublic(identifiants);
            d.setDerniereActivite(horloge.instant());
            depot.saveAndFlush(d);
            return new PhotoSav(image.url(), photos.size());
        } catch (RuntimeException e) {
            envoiImages.annuler(image, "photo SAV " + id + " non enregistrée");
            throw e;
        }
    }

    /**
     * Retire une photo (envoyée par erreur, floue, ou ne devant pas rester). Le fichier est supprimé du stockage après la
     * validation de la transaction. Renvoie le nombre de photos restantes.
     */
    @Transactional
    public PhotoSav retirerPhoto(Long id, String url) {
        DemandeSav d = trouver(id);
        List<String> photos = new ArrayList<>(d.getPhotos());
        int position = url == null ? -1 : photos.indexOf(url);
        if (position < 0) {
            throw new RessourceIntrouvableException("Photo", String.valueOf(url));
        }
        List<String> identifiants = new ArrayList<>(identifiantsPhotos(d));
        String idPublic = position < identifiants.size() ? identifiants.get(position) : null;
        photos.remove(position);
        if (position < identifiants.size()) {
            identifiants.remove(position);
        }
        d.setPhotos(photos);
        d.setPhotosIdPublic(identifiants);
        d.setDerniereActivite(horloge.instant());
        try {
            depot.saveAndFlush(d);
        } catch (OptimisticLockingFailureException e) {
            throw conflit();
        }
        if (idPublic != null) {
            evenements.publishEvent(new MediaRetire(idPublic, TypeRessource.IMAGE, "photo SAV " + id + " retirée par l'équipe"));
        }
        return new PhotoSav(url, photos.size());
    }

    /**
     * Commandes à proposer pour saisir une demande : recherche par numéro (CMD-…), par téléphone (chiffres, espaces et
     * indicatif ignorés) ou par nom, les plus récentes d'abord, 10 au plus. Celles qui ne sont ni expédiées ni livrées sont
     * renvoyées aussi, marquées non éligibles : l'équipe comprend pourquoi la commande attendue n'est pas utilisable.
     */
    @Transactional(readOnly = true)
    public List<CommandeSav> chercherCommandes(String q) {
        if (q == null || q.strip().length() < 3) {
            throw new ParametreInvalideException("q", "Saisissez au moins 3 caractères : numéro de commande, téléphone ou nom.");
        }
        String texte = q.strip().toLowerCase();
        String chiffres = texte.replaceAll("[^0-9]", "");
        boolean parTelephone = chiffres.length() >= 4;
        // position() plutôt que like : aucun caractère joker à neutraliser dans la saisie
        List<Long> ids = jdbc.sql("""
                select c.id from commande c
                where position(unaccent(:texte) in unaccent(lower(concat_ws(' ', c.numero, c.nom_client)))) > 0
                   or (:parTelephone and position(:chiffres in regexp_replace(c.telephone_client, '[^0-9]', '', 'g')) > 0)
                order by c.date_creation desc, c.id desc limit 10
                """).param("texte", texte).param("parTelephone", parTelephone)
                .param("chiffres", chiffres).query(Long.class).list();
        List<CommandeSav> resultat = new ArrayList<>();
        for (Long id : ids) {
            commandeDepot.findById(id).ifPresent(c -> resultat.add(new CommandeSav(c.getId(), c.getNumero(), c.getStatut().name(),
                    c.getNomClient(), c.getTelephoneClient(), c.getDateCreation(), COMMANDES_ADMISES.contains(c.getStatut()),
                    // type-ligne: produit
                    c.lignesProduit().stream().map(l -> new LigneSav(l.getId(), l.getNomProduit(), l.getSku(), l.getQuantite())).toList())));
        }
        return resultat;
    }

    // ------------------------------------------------------------------------------------------------ aides

    private static List<String> identifiantsPhotos(DemandeSav d) {
        return d.getPhotosIdPublic() == null ? List.of() : d.getPhotosIdPublic();
    }

    private Resultat enregistrer(DemandeSav d, Map<String, Object> avant) {
        try {
            d.setDerniereActivite(horloge.instant());
            depot.saveAndFlush(d);
        } catch (OptimisticLockingFailureException e) {
            throw conflit();
        }
        return new Resultat(detail(d), avant, instantane(d));
    }

    private DemandeSav verrouiller(Long id, long version) {
        DemandeSav d = trouver(id);
        if (d.getVersion() != version) {
            throw conflit();
        }
        return d;
    }

    private DemandeSav trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Demande SAV", String.valueOf(id)));
    }

    private static StatutSav statutValide(String statut) {
        try {
            return StatutSav.valueOf(statut);
        } catch (IllegalArgumentException e) {
            throw new ParametreInvalideException("statut", "Statut inconnu : " + statut);
        }
    }

    private Utilisateur acteur() {
        Long id = JournalAdministration.acteurCourant().id();
        return id == null ? null : utilisateurDepot.findById(id).orElse(null);
    }

    private static String nomActeur(Utilisateur u) {
        return u == null ? "Équipe" : (u.getPrenom() + " " + u.getNom()).strip();
    }

    private static SavDetail detail(DemandeSav d) {
        Commande c = d.getCommande();
        LigneCommande l = d.getLigneCommande();
        List<MessageSavAdmin> messages = d.getMessages().stream()
                .map(m -> new MessageSavAdmin(m.getId(), m.getNomAuteur(), m.isDeLaBoutique(), m.isNoteInterne(), m.getContenu(),
                        m.getDateCreation())).toList();
        return new SavDetail(d.getId(), d.getVersion(), c.getId(), c.getNumero(), c.getStatut().name(),
                c.getUtilisateur() == null ? null : c.getUtilisateur().getId(), c.getNomClient(), c.getEmailClient(),
                c.getTelephoneClient(), l == null ? null : new LigneSav(l.getId(), l.getNomProduit(), l.getSku(), l.getQuantite()),
                d.getMotif(), d.getDescription(), List.copyOf(d.getPhotos()), d.getStatut(), d.isCreeeParEquipe(), messages,
                d.getDateCreation(), d.getDateModification());
    }

    private static Map<String, Object> instantane(DemandeSav d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("statut", d.getStatut().name());
        m.put("messages", d.getMessages().size());
        m.put("photos", d.getPhotos().size());
        return m;
    }

    private static ConflitException conflit() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette demande a été modifiée entre-temps par quelqu'un d'autre : rechargez-la avant de réessayer.");
    }

    /** Pour les tests et l'écran : une demande close n'attend plus de réponse. */
    public static boolean estClose(StatutSav statut) {
        return CLOS.contains(statut);
    }
}
