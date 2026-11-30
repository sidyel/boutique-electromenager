package sn.boutique.relationclient.service;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.apresvente.depot.AvisDepot;
import sn.boutique.apresvente.modele.Avis;
import sn.boutique.apresvente.modele.StatutAvis;
import sn.boutique.apresvente.service.AvisPublicService;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.relationclient.dto.RelationClient.AvisAdmin;

/**
 * Modération des avis (6f-3) : approuver, rejeter (motif obligatoire, jamais montré au public) et répondre au nom de la boutique.
 * <p>
 * Règles d'affichage de l'ADR 0004 : la signature affichée est celle que le public verra (« Prénom I. », « Client vérifié »,
 * « Client »). Seuls les avis approuvés comptent dans la note du produit (recalculée par trigger) ; tout changement vide donc
 * les caches publics. Verrou de version : deux modérateurs ne s'écrasent pas.
 */
@Service
@RequiredArgsConstructor
public class AvisAdminService {

    private static final int TAILLE_MAX = 100;

    public record Resultat(AvisAdmin avis, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final AvisDepot depot;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public PageReponse<AvisAdmin> lister(String statut, String q, int page, int taille) {
        if (taille < 1 || taille > TAILLE_MAX || page < 1) {
            throw new ParametreInvalideException("page", "Page ou taille hors limites.");
        }
        StatutAvis filtre = statut == null || statut.isBlank() || statut.equals("TOUS") ? null : statutValide(statut);
        String motif = "%" + (q == null ? "" : q.strip().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        boolean recherche = q != null && !q.isBlank();
        String where = " where (cast(:statut as varchar) is null or a.statut = :statut)"
                + (recherche ? " and unaccent(lower(concat_ws(' ', p.nom, a.nom_auteur, a.titre, a.commentaire))) like unaccent(:motif) escape '\\'" : "");
        JdbcClient.StatementSpec comptage = jdbc.sql("select count(*) from avis a join produit p on p.id = a.produit_id" + where)
                .param("statut", filtre == null ? null : filtre.name());
        JdbcClient.StatementSpec liste = jdbc.sql("select a.id from avis a join produit p on p.id = a.produit_id" + where
                        + " order by (a.statut = 'EN_ATTENTE') desc, a.date_creation desc, a.id desc limit :taille offset :decalage")
                .param("statut", filtre == null ? null : filtre.name()).param("taille", taille)
                .param("decalage", (long) (page - 1) * taille);
        if (recherche) {
            comptage = comptage.param("motif", motif);
            liste = liste.param("motif", motif);
        }
        long total = comptage.query(Long.class).single();
        List<AvisAdmin> elements = liste.query(Long.class).list().stream().map(id -> versAdmin(trouver(id))).toList();
        return PageReponse.de(elements, page, taille, total);
    }

    @Transactional(readOnly = true)
    public AvisAdmin lire(Long id) {
        return versAdmin(trouver(id));
    }

    @Transactional
    public Resultat approuver(Long id, long version) {
        Avis a = verrouiller(id, version);
        Map<String, Object> avant = instantane(a);
        a.setStatut(StatutAvis.APPROUVE);
        a.setMotifRejet(null);
        a.setDateModeration(horloge.instant());
        return enregistrer(a, avant, "approbation de l'avis " + id);
    }

    @Transactional
    public Resultat rejeter(Long id, long version, String motif) {
        String raison = motif == null ? "" : motif.strip();
        if (raison.length() < 5) {
            throw new ParametreInvalideException("motif", "Indiquez la raison du rejet (5 caractères au moins).");
        }
        Avis a = verrouiller(id, version);
        Map<String, Object> avant = instantane(a);
        a.setStatut(StatutAvis.REJETE);
        a.setMotifRejet(raison);
        a.setDateModeration(horloge.instant());
        return enregistrer(a, avant, "rejet de l'avis " + id);
    }

    /** Réponse de la boutique, visible sous l'avis approuvé ; vide : réponse retirée. */
    @Transactional
    public Resultat repondre(Long id, long version, String reponse) {
        Avis a = verrouiller(id, version);
        Map<String, Object> avant = instantane(a);
        String texte = reponse == null || reponse.isBlank() ? null : reponse.strip();
        if (texte == null) {
            a.setReponseBoutique(null);
            a.setDateReponse(null);
        } else {
            a.repondre(texte, horloge.instant());
        }
        return enregistrer(a, avant, "réponse à l'avis " + id);
    }

    // ------------------------------------------------------------------------------------------------ aides

    private Resultat enregistrer(Avis a, Map<String, Object> avant, String origine) {
        try {
            depot.saveAndFlush(a);
        } catch (OptimisticLockingFailureException e) {
            throw conflit();
        }
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
        return new Resultat(versAdmin(a), avant, instantane(a));
    }

    private Avis verrouiller(Long id, long version) {
        Avis a = trouver(id);
        if (a.getVersion() != version) {
            throw conflit();
        }
        return a;
    }

    private Avis trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Avis", String.valueOf(id)));
    }

    private static StatutAvis statutValide(String statut) {
        try {
            return StatutAvis.valueOf(statut);
        } catch (IllegalArgumentException e) {
            throw new ParametreInvalideException("statut", "Statut inconnu : " + statut);
        }
    }

    private static AvisAdmin versAdmin(Avis a) {
        return new AvisAdmin(a.getId(), a.getVersion(), a.getProduit().getId(), a.getProduit().getNom(), a.getProduit().getSlug(),
                a.getUtilisateur() == null ? null : a.getUtilisateur().getId(), AvisPublicService.signature(a), a.getNote(),
                a.getTitre(), a.getCommentaire(), List.copyOf(a.getPhotos()), a.isAchatVerifie(), a.getStatut().name(),
                a.getMotifRejet(), a.getReponseBoutique(), a.getDateReponse(), a.getDateCreation(), a.getDateModeration());
    }

    private static Map<String, Object> instantane(Avis a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("statut", a.getStatut().name());
        m.put("motifRejet", a.getMotifRejet());
        m.put("reponseBoutique", a.getReponseBoutique());
        return m;
    }

    private static ConflitException conflit() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cet avis a été modifié entre-temps par quelqu'un d'autre : rechargez la liste avant de réessayer.");
    }
}
