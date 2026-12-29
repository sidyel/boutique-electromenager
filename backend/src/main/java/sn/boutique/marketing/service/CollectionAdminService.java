package sn.boutique.marketing.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.marketing.depot.CollectionDepot;
import sn.boutique.marketing.dto.CollectionAdmin.Detail;
import sn.boutique.marketing.dto.CollectionAdmin.Ligne;
import sn.boutique.marketing.dto.CollectionAdmin.ProduitCollection;
import sn.boutique.marketing.dto.CollectionAdmin.ProduitRecherche;
import sn.boutique.marketing.dto.CollectionAdmin.Requete;
import sn.boutique.marketing.modele.Collection;
import sn.boutique.noyau.erreur.ConfirmationRenommage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Collections (pages de campagne, 6d) : produits dans l'ordre choisi, période de visibilité, indexation.
 * <p>
 * Les écritures ne vident pas seulement le cache de la collection : tout changement publie {@link DonneesPubliquesModifiees}.
 * Un produit retiré du catalogue ne peut pas être ajouté (il redirige ailleurs) ; un produit masqué ensuite reste dans la
 * liste, signalé, et la page publique l'ignore.
 */
@Service
@RequiredArgsConstructor
public class CollectionAdminService {

    private static final int LONGUEUR_SLUG = 120;
    private static final int RESULTATS_MAX = 20;

    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final CollectionDepot depot;
    private final ProduitDepot produitDepot;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ---------------------------------------------------------------------------------------------- lecture

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        Instant maintenant = horloge.instant();
        return jdbc.sql("""
                        select c.id, c.titre, c.slug, c.actif, c.indexable, c.date_debut, c.date_fin,
                               (select count(*) from collection_produit cp where cp.collection_id = c.id) as produits
                          from collection c order by c.date_creation desc, c.id desc
                        """)
                .query((rs, i) -> {
                    Instant debut = rs.getTimestamp("date_debut") == null ? null : rs.getTimestamp("date_debut").toInstant();
                    Instant fin = rs.getTimestamp("date_fin") == null ? null : rs.getTimestamp("date_fin").toInstant();
                    boolean actif = rs.getBoolean("actif");
                    return new Ligne(rs.getLong("id"), rs.getString("titre"), rs.getString("slug"), actif,
                            rs.getBoolean("indexable"), debut, fin, etat(actif, debut, fin, maintenant), rs.getInt("produits"));
                }).list();
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    /** Produits actifs et publiés à proposer à l'ajout (nom, marque ou SKU). */
    @Transactional(readOnly = true)
    public List<ProduitRecherche> rechercherProduits(String q) {
        if (q == null || q.isBlank()) {
            return List.of();
        }
        String motif = "%" + q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select p.id, p.slug, p.nom, m.nom as marque, p.prix_minimum, (p.stock_total > 0) as en_stock
                          from produit p join marque m on m.id = p.marque_id
                         where p.actif and p.date_retrait is null
                           and (p.nom ilike :motif escape '\\' or m.nom ilike :motif escape '\\'
                                or exists (select 1 from variante_produit v where v.produit_id = p.id and v.sku ilike :motif escape '\\'))
                         order by p.nom limit :max
                        """)
                .param("motif", motif).param("max", RESULTATS_MAX)
                .query((rs, i) -> new ProduitRecherche(rs.getLong("id"), rs.getString("slug"), rs.getString("nom"),
                        rs.getString("marque"), rs.getObject("prix_minimum") == null ? null : rs.getLong("prix_minimum"),
                        rs.getBoolean("en_stock")))
                .list();
    }

    // ---------------------------------------------------------------------------------------------- écriture

    @Transactional
    public Detail creer(Requete requete) {
        verifierPeriode(requete);
        String slug = requete.slug() == null || requete.slug().isBlank() ? Slugs.depuis(requete.titre(), LONGUEUR_SLUG) : requete.slug();
        verifierSlugLibre(slug, null);
        Collection c = new Collection(requete.titre().strip(), slug);
        appliquer(c, requete);
        enregistrer(c);
        publier("création de la collection " + slug);
        return detail(c);
    }

    /** Modification sans confirmation de renommage : refusée si la collection, qui contient des produits, change de titre ou d'adresse. */
    @Transactional
    public Resultat modifier(Long id, Requete requete) {
        return modifier(id, requete, false);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete, boolean renommageConfirme) {
        Collection c = trouver(id);
        if (requete.version() == null || requete.version() != c.getVersion()) {
            throw conflitConcurrent();
        }
        verifierPeriode(requete);
        String slug = requete.slug() == null || requete.slug().isBlank() ? c.getSlug() : requete.slug();
        verifierSlugLibre(slug, id);
        int produits = c.getProduits().size();
        ConfirmationRenommage.verifier(renommageConfirme, c.getTitre(), requete.titre().strip(), c.getSlug(), slug, produits,
                "Cette collection contient " + ConfirmationRenommage.nombre(produits, "produit", "produits")
                        + " : son titre passera de « " + c.getTitre() + " » à « " + requete.titre().strip() + " »",
                "L'ancienne adresse /collection/" + c.getSlug() + " ne répondra plus (pas de redirection pour les collections) :"
                        + " pensez aux publicités et aux liens qui y mènent.");
        Map<String, Object> avant = instantane(c);
        c.setTitre(requete.titre().strip());
        c.setSlug(slug);
        appliquer(c, requete);
        enregistrer(c);
        Map<String, Object> apres = instantane(c);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!java.util.Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, avant.get(cle));
                apresChange.put(cle, valeur);
            }
        });
        publier("collection " + slug);
        return new Resultat(detail(c), avantChange, apresChange);
    }

    @Transactional
    public Map<String, Object> supprimer(Long id) {
        Collection c = trouver(id);
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("titre", c.getTitre());
        resume.put("slug", c.getSlug());
        resume.put("produits", c.getProduits().size());
        depot.delete(c);
        depot.flush();
        publier("suppression de la collection " + resume.get("slug"));
        return resume;
    }

    // ---------------------------------------------------------------------------------------------- aides

    private void appliquer(Collection c, Requete requete) {
        c.setDescription(vide(requete.description()));
        c.setActif(requete.actif());
        c.setIndexable(requete.indexable());
        c.setDateDebut(requete.dateDebut());
        c.setDateFin(requete.dateFin());
        c.setMetaTitre(vide(requete.metaTitre()));
        c.setMetaDescription(vide(requete.metaDescription()));
        List<Long> ids = requete.produitIds() == null ? List.of() : requete.produitIds();
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new RegleMetierException("PRODUIT_EN_DOUBLE", "Un produit ne peut figurer qu'une fois dans la collection.");
        }
        Map<Long, Produit> trouves = produitDepot.findAllById(ids).stream().collect(Collectors.toMap(Produit::getId, p -> p));
        List<Produit> ordonnes = new ArrayList<>();
        for (Long idProduit : ids) {
            Produit p = trouves.get(idProduit);
            if (p == null) {
                throw new RegleMetierException("PRODUIT_INCONNU", "Le produit n° " + idProduit + " n'existe pas.");
            }
            boolean dejaDedans = c.getProduits().stream().anyMatch(existant -> existant.getId().equals(idProduit));
            if (p.getDateRetrait() != null && !dejaDedans) {
                throw new RegleMetierException("PRODUIT_RETIRE", "« " + p.getNom() + " » est retiré du catalogue : il ne peut plus être ajouté.");
            }
            ordonnes.add(p);
        }
        // Même contenu dans le même ordre : on ne réécrit pas la table de liaison
        List<Long> actuels = c.getProduits().stream().map(Produit::getId).toList();
        if (!actuels.equals(ids)) {
            c.getProduits().clear();
            c.getProduits().addAll(ordonnes);
        }
    }

    private static void verifierPeriode(Requete requete) {
        if (requete.dateDebut() != null && requete.dateFin() != null && !requete.dateFin().isAfter(requete.dateDebut())) {
            throw new RegleMetierException("PERIODE_INVALIDE", "La date de fin doit suivre la date de début.");
        }
    }

    private void verifierSlugLibre(String slug, Long idCourant) {
        jdbc.sql("select titre from collection where slug = :slug and id <> coalesce(:courant, -1)")
                .param("slug", slug).param("courant", idCourant).query(String.class).optional().ifPresent(titre -> {
                    throw new ConflitException("SLUG_DEJA_UTILISE", "L'adresse « " + slug + " » est déjà celle de la collection « " + titre + " ».");
                });
    }

    private Detail detail(Collection c) {
        Instant maintenant = horloge.instant();
        List<ProduitCollection> produits = c.getProduits().stream()
                .map(p -> new ProduitCollection(p.getId(), p.getSlug(), p.getNom(), p.getMarque().getNom(), p.getPrixMinimum(),
                        p.isActif() && p.getDateRetrait() == null, p.getStockTotal() > 0))
                .toList();
        return new Detail(c.getId(), c.getVersion(), c.getTitre(), c.getSlug(), c.getDescription(), c.isActif(), c.isIndexable(),
                c.getDateDebut(), c.getDateFin(), c.getMetaTitre(), c.getMetaDescription(),
                etat(c.isActif(), c.getDateDebut(), c.getDateFin(), maintenant), produits);
    }

    static String etat(boolean actif, Instant debut, Instant fin, Instant maintenant) {
        if (!actif) {
            return "INACTIVE";
        }
        if (debut != null && maintenant.isBefore(debut)) {
            return "PROGRAMMEE";
        }
        if (fin != null && !maintenant.isBefore(fin)) {
            return "TERMINEE";
        }
        return "ACTIVE";
    }

    private static Map<String, Object> instantane(Collection c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("titre", c.getTitre());
        m.put("slug", c.getSlug());
        m.put("description", c.getDescription());
        m.put("actif", c.isActif());
        m.put("indexable", c.isIndexable());
        m.put("dateDebut", c.getDateDebut() == null ? null : c.getDateDebut().toString());
        m.put("dateFin", c.getDateFin() == null ? null : c.getDateFin().toString());
        m.put("metaTitre", c.getMetaTitre());
        m.put("metaDescription", c.getMetaDescription());
        m.put("produitIds", c.getProduits().stream().map(Produit::getId).toList());
        return m;
    }

    private Collection trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Collection", String.valueOf(id)));
    }

    private void enregistrer(Collection c) {
        try {
            depot.saveAndFlush(c);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette collection a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
