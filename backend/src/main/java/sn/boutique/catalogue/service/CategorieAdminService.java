package sn.boutique.catalogue.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.dto.CategorieAdmin.Detail;
import sn.boutique.catalogue.dto.CategorieAdmin.Noeud;
import sn.boutique.catalogue.dto.CategorieAdmin.OrdreRequete;
import sn.boutique.catalogue.dto.CategorieAdmin.Requete;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.media.EnvoiImages;
import sn.boutique.media.EnvoiImages.ImageEnvoyee;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.media.UsageImage;
import sn.boutique.noyau.erreur.ConfirmationRenommage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Catégories dans le back-office (6d) : arbre réordonnable, image, bannière, texte éditorial (SEO), catégorie Google.
 * <ul>
 *   <li>Changement d'adresse : l'ancienne adresse redirige (301) vers la nouvelle, sans chaîne ({@link GestionSlugs}).</li>
 *   <li>Désactivation : l'adresse redirige (301) vers la catégorie parente active la plus proche, sinon 410
 *       ({@code RedirectionService}) ; refusée tant qu'une sous-catégorie est active.</li>
 *   <li>Suppression : impossible tant que la catégorie contient des produits ou des sous-catégories.</li>
 *   <li>Une catégorie modifiée entre-temps par quelqu'un d'autre n'est jamais écrasée (409).</li>
 * </ul>
 * Toute écriture publie {@link DonneesPubliquesModifiees} (caches publics vidés).
 */
@Service
@RequiredArgsConstructor
public class CategorieAdminService {

    static final int LONGUEUR_SLUG = 140;
    /** Profondeur maximale de l'arbre (racine = 1) : « Froid › Congélateurs › Coffres ». */
    public static final int PROFONDEUR_MAX = 3;

    /** Résultat d'une modification : la fiche relue et les champs changés (journal avant/après). */
    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final CategorieDepot depot;
    private final GestionSlugs slugs;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final EnvoiImages envoiImages;
    private final TransactionTemplate transaction;
    private final Clock horloge;

    // ---------------------------------------------------------------------------------------------- lecture

    /** Toutes les catégories, actives ou non, à plat : parent d'abord, puis position. */
    @Transactional(readOnly = true)
    public List<Noeud> arbre() {
        return jdbc.sql("""
                        select c.id, c.version, c.nom, c.slug, c.parent_id, c.actif, c.position,
                               (select count(*) from produit p where p.categorie_id = c.id) as produits,
                               (select count(*) from produit p where p.categorie_id = c.id and p.actif) as publies
                          from categorie c
                         order by c.parent_id nulls first, c.position, c.nom, c.id
                        """)
                .query((rs, i) -> new Noeud(rs.getLong("id"), rs.getLong("version"), rs.getString("nom"),
                        rs.getString("slug"), (Long) rs.getObject("parent_id"), rs.getBoolean("actif"),
                        rs.getInt("position"), rs.getInt("produits"), rs.getInt("publies")))
                .list();
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    // ---------------------------------------------------------------------------------------------- écriture

    @Transactional
    public Detail creer(Requete requete) {
        return creer(requete, false);
    }

    /** {@code recupererAdresse} : l'adresse demandée peut être reprise à l'ancien nom d'une autre catégorie (redirection supprimée). */
    @Transactional
    public Detail creer(Requete requete, boolean recupererAdresse) {
        Categorie parent = requete.parentId() == null ? null : parent(requete.parentId());
        if (parent != null && profondeur(parent) + 1 > PROFONDEUR_MAX) {
            throw profondeurDepassee();
        }
        String slug = slugDemande(requete);
        verifierAdresse(slug, null, recupererAdresse);
        boolean actif = requete.actif() == null || requete.actif();
        if (actif && parent != null && !parent.isActif()) {
            throw new RegleMetierException("CATEGORIE_PARENT_INACTIF",
                    "La catégorie parente « " + parent.getNom() + " » est désactivée : activez-la d'abord ou créez celle-ci désactivée.");
        }
        Categorie categorie = new Categorie(requete.nom().strip(), slug);
        categorie.setParent(parent);
        categorie.setActif(actif);
        categorie.setPosition(prochainePosition(parent == null ? null : parent.getId()));
        appliquerTextes(categorie, requete);
        depot.saveAndFlush(categorie);
        publier("création de la catégorie " + slug);
        return detail(categorie);
    }

    /** Modification sans confirmation de renommage : refusée si la catégorie, qui contient des produits, change de nom ou d'adresse. */
    @Transactional
    public Resultat modifier(Long id, Requete requete) {
        return modifier(id, requete, false, false);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete, boolean renommageConfirme, boolean recupererAdresse) {
        Categorie categorie = trouver(id);
        if (requete.version() == null || requete.version() != categorie.getVersion()) {
            throw conflitConcurrent();
        }
        String nomDemande = requete.nom().strip();
        String slugDemande = requete.slug() == null || requete.slug().isBlank() ? categorie.getSlug() : requete.slug();
        if (!slugDemande.equals(categorie.getSlug())) {
            // Adresse prise : signalée (ou récupérée) avant de demander la confirmation du renommage
            verifierAdresse(slugDemande, id, recupererAdresse);
        }
        // Produits de la catégorie et de ses sous-catégories (brouillons compris) : leur fil d'Ariane change aussi
        int produits = jdbc.sql("""
                        with recursive bas(id) as (
                            select id from categorie where id = :id
                            union all select c.id from categorie c join bas b on c.parent_id = b.id)
                        select count(*) from produit where categorie_id in (select id from bas)""")
                .param("id", id).query(Integer.class).single();
        ConfirmationRenommage.verifier(renommageConfirme, categorie.getNom(), nomDemande, categorie.getSlug(), slugDemande,
                produits, ConfirmationRenommage.nombre(produits,
                        "produit (brouillons et sous-catégories compris) sera rangé", "produits (brouillons et sous-catégories compris) seront rangés")
                        + " sous « " + nomDemande + " » au lieu de « " + categorie.getNom() + " »",
                "L'adresse /categorie/" + categorie.getSlug() + " redirigera définitivement (301) vers /categorie/" + slugDemande + ".");
        Map<String, Object> avant = new LinkedHashMap<>();
        Map<String, Object> apres = new LinkedHashMap<>();

        noter(avant, apres, "nom", categorie.getNom(), requete.nom().strip());
        categorie.setNom(requete.nom().strip());

        String nouveauSlug = requete.slug() == null || requete.slug().isBlank() ? categorie.getSlug() : requete.slug();
        if (!nouveauSlug.equals(categorie.getSlug())) {
            slugs.verifierLibre(TypeEntiteSlug.CATEGORIE, nouveauSlug, id, depot.findBySlug(nouveauSlug).map(Categorie::getId),
                    "une autre catégorie");
            slugs.enregistrerChangement(TypeEntiteSlug.CATEGORIE, id, categorie.getSlug(), nouveauSlug);
            noter(avant, apres, "slug", categorie.getSlug(), nouveauSlug);
            categorie.setSlug(nouveauSlug);
        }

        Long ancienParent = categorie.getParent() == null ? null : categorie.getParent().getId();
        if (!Objects.equals(ancienParent, requete.parentId())) {
            Categorie nouveauParent = requete.parentId() == null ? null : parent(requete.parentId());
            verifierDeplacement(categorie, nouveauParent);
            noter(avant, apres, "parentId", ancienParent, requete.parentId());
            categorie.setParent(nouveauParent);
            categorie.setPosition(prochainePosition(requete.parentId()));
        }

        if (requete.actif() != null && requete.actif() != categorie.isActif()) {
            verifierActivation(categorie, requete.actif());
            noter(avant, apres, "actif", categorie.isActif(), requete.actif());
            categorie.setActif(requete.actif());
        }

        Map<String, Object> avantTextes = textes(categorie);
        appliquerTextes(categorie, requete);
        Map<String, Object> apresTextes = textes(categorie);
        apresTextes.forEach((cle, valeur) -> noter(avant, apres, cle, avantTextes.get(cle), valeur));

        enregistrer(categorie);
        publier("catégorie " + categorie.getSlug());
        return new Resultat(detail(categorie), avant, apres);
    }

    /** Nouvel ordre des sous-catégories d'une catégorie : la liste doit citer chacune d'elles, une seule fois. */
    @Transactional
    public List<Noeud> ordonner(OrdreRequete requete) {
        List<Long> actuels = jdbc.sql("select id from categorie where parent_id is not distinct from cast(:p as bigint)")
                .param("p", requete.parentId()).query(Long.class).list();
        if (requete.ids().size() != actuels.size() || !new HashSet<>(requete.ids()).equals(new HashSet<>(actuels))) {
            throw new RegleMetierException("ORDRE_INCOMPLET",
                    "La liste doit citer chaque catégorie de ce niveau, une seule fois (rechargez la page).");
        }
        OffsetDateTime maintenant = OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
        for (int rang = 0; rang < requete.ids().size(); rang++) {
            jdbc.sql("update categorie set position = :rang, version = version + 1, date_modification = :maintenant where id = :id")
                    .param("rang", rang).param("maintenant", maintenant).param("id", requete.ids().get(rang)).update();
        }
        publier("ordre des catégories");
        return arbre();
    }

    /** Suppression d'une catégorie vide, sans sous-catégorie. Renvoie un résumé pour le journal. */
    @Transactional
    public Map<String, Object> supprimer(Long id) {
        Categorie categorie = trouver(id);
        int produits = nombre("select count(*) from produit where categorie_id = :id", id);
        if (produits > 0) {
            throw new ConflitException("CATEGORIE_NON_VIDE", "Cette catégorie contient " + produits
                    + " produit(s) : déplacez-les dans une autre catégorie (ou supprimez-les) avant de la supprimer.");
        }
        if (!categorie.getEnfants().isEmpty()) {
            throw new ConflitException("CATEGORIE_A_DES_SOUS_CATEGORIES", "Cette catégorie a "
                    + categorie.getEnfants().size() + " sous-catégorie(s) : supprimez-les ou déplacez-les d'abord.");
        }
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("slug", categorie.getSlug());
        resume.put("intitule", categorie.getNom());
        resume.put("definitions", nombre("select count(*) from definition_caracteristique where categorie_id = :id", id));
        retirerFichier(categorie.getImageIdPublic(), "suppression de la catégorie " + categorie.getSlug());
        retirerFichier(categorie.getBanniereIdPublic(), "suppression de la catégorie " + categorie.getSlug());
        depot.delete(categorie);
        depot.flush();
        jdbc.sql("delete from historique_slug where type_entite = 'CATEGORIE' and entite_id = :id").param("id", id).update();
        publier("suppression de la catégorie " + resume.get("slug"));
        return resume;
    }

    // ---------------------------------------------------------------------------------------------- images

    /**
     * Remplace l'image (tuile de l'accueil) ou la bannière (en-tête de la page). Vérification et envoi hors transaction ;
     * l'ancien fichier est supprimé après la validation, le nouveau est annulé si l'enregistrement échoue.
     */
    public Detail remplacerImage(Long id, MultipartFile fichier, boolean banniere) {
        String slug = transaction.execute(statut -> trouver(id).getSlug());
        ImageEnvoyee image = envoiImages.envoyer(fichier, banniere ? UsageImage.BANNIERE : UsageImage.PRODUIT,
                (banniere ? "banniere-" : "image-") + slug);
        try {
            return transaction.execute(statut -> {
                Categorie categorie = trouver(id);
                String ancien = banniere ? categorie.getBanniereIdPublic() : categorie.getImageIdPublic();
                if (banniere) {
                    categorie.setBanniereUrl(image.url());
                    categorie.setBanniereIdPublic(image.idPublic());
                } else {
                    categorie.setImageUrl(image.url());
                    categorie.setImageIdPublic(image.idPublic());
                }
                enregistrer(categorie);
                retirerFichier(ancien, "remplacement de l'image de la catégorie " + categorie.getSlug());
                publier("image de la catégorie " + categorie.getSlug());
                return detail(categorie);
            });
        } catch (RuntimeException e) {
            envoiImages.annuler(image, "enregistrement impossible, catégorie " + id);
            throw e;
        }
    }

    @Transactional
    public Detail retirerImage(Long id, boolean banniere) {
        Categorie categorie = trouver(id);
        if (banniere) {
            retirerFichier(categorie.getBanniereIdPublic(), "retrait de la bannière de " + categorie.getSlug());
            categorie.setBanniereUrl(null);
            categorie.setBanniereIdPublic(null);
        } else {
            retirerFichier(categorie.getImageIdPublic(), "retrait de l'image de " + categorie.getSlug());
            categorie.setImageUrl(null);
            categorie.setImageIdPublic(null);
        }
        enregistrer(categorie);
        publier("image de la catégorie " + categorie.getSlug());
        return detail(categorie);
    }

    // ---------------------------------------------------------------------------------------------- règles

    private void verifierDeplacement(Categorie categorie, Categorie nouveauParent) {
        for (Categorie p = nouveauParent; p != null; p = p.getParent()) {
            if (p.getId().equals(categorie.getId())) {
                throw new RegleMetierException("CATEGORIE_PARENT_INVALIDE",
                        "Une catégorie ne peut pas être placée dans elle-même ni dans l'une de ses sous-catégories.");
            }
        }
        int niveauParent = nouveauParent == null ? 0 : profondeur(nouveauParent);
        if (niveauParent + hauteur(categorie) > PROFONDEUR_MAX) {
            throw profondeurDepassee();
        }
        if (categorie.isActif() && nouveauParent != null && !nouveauParent.isActif()) {
            throw new RegleMetierException("CATEGORIE_PARENT_INACTIF",
                    "La catégorie « " + nouveauParent.getNom() + " » est désactivée : une catégorie active ne peut pas s'y trouver.");
        }
    }

    private void verifierActivation(Categorie categorie, boolean actif) {
        if (actif) {
            if (categorie.getParent() != null && !categorie.getParent().isActif()) {
                throw new RegleMetierException("CATEGORIE_PARENT_INACTIF", "La catégorie parente « "
                        + categorie.getParent().getNom() + " » est désactivée : activez-la d'abord.");
            }
        } else {
            long actives = categorie.getEnfants().stream().filter(Categorie::isActif).count();
            if (actives > 0) {
                throw new RegleMetierException("CATEGORIE_ENFANTS_ACTIFS", "Cette catégorie a " + actives
                        + " sous-catégorie(s) active(s) : désactivez-les d'abord (leurs adresses redirigeront aussi vers la catégorie parente).");
            }
        }
    }

    private static int profondeur(Categorie categorie) {
        int niveaux = 0;
        for (Categorie c = categorie; c != null; c = c.getParent()) {
            niveaux++;
        }
        return niveaux;
    }

    /** Nombre de niveaux de la catégorie et de ses descendantes (une feuille : 1). */
    private static int hauteur(Categorie categorie) {
        int hauteur = 1;
        for (Categorie enfant : categorie.getEnfants()) {
            hauteur = Math.max(hauteur, 1 + hauteur(enfant));
        }
        return hauteur;
    }

    private static RegleMetierException profondeurDepassee() {
        return new RegleMetierException("CATEGORIE_TROP_PROFONDE",
                "L'arbre des catégories est limité à " + PROFONDEUR_MAX + " niveaux.");
    }

    private int prochainePosition(Long parentId) {
        return jdbc.sql("select coalesce(max(position), -1) + 1 from categorie where parent_id is not distinct from cast(:p as bigint)")
                .param("p", parentId).query(Integer.class).single();
    }

    // ---------------------------------------------------------------------------------------------- aides

    private void verifierAdresse(String slug, Long id, boolean recuperer) {
        slugs.verifierLibreOuRecuperer(TypeEntiteSlug.CATEGORIE, slug, id, depot.findBySlug(slug).map(Categorie::getId),
                "une autre catégorie", recuperer,
                autre -> "la catégorie « " + depot.findById(autre).map(Categorie::getNom).orElse("n° " + autre) + " »", "/categorie/");
    }

    private Categorie trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Catégorie", String.valueOf(id)));
    }

    private Categorie parent(Long id) {
        return depot.findById(id).orElseThrow(() -> new RegleMetierException("CATEGORIE_PARENT_INCONNUE",
                "La catégorie parente n° " + id + " n'existe pas."));
    }

    private static String slugDemande(Requete requete) {
        String slug = requete.slug() == null || requete.slug().isBlank()
                ? Slugs.depuis(requete.nom(), LONGUEUR_SLUG) : requete.slug();
        if (slug.isBlank()) {
            throw new RegleMetierException("SLUG_INVALIDE", "Le nom ne permet pas de fabriquer une adresse : saisissez-en une.");
        }
        return slug;
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    private static void appliquerTextes(Categorie categorie, Requete requete) {
        categorie.setDescription(vide(requete.description()));
        categorie.setMetaTitre(vide(requete.metaTitre()));
        categorie.setMetaDescription(vide(requete.metaDescription()));
        categorie.setTexteSeo(vide(requete.texteSeo()));
        categorie.setCategorieGoogle(vide(requete.categorieGoogle()));
    }

    private static Map<String, Object> textes(Categorie c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("description", c.getDescription());
        m.put("metaTitre", c.getMetaTitre());
        m.put("metaDescription", c.getMetaDescription());
        m.put("texteSeo", c.getTexteSeo() == null ? null : c.getTexteSeo().length() + " caractères");
        m.put("categorieGoogle", c.getCategorieGoogle());
        return m;
    }

    private static void noter(Map<String, Object> avant, Map<String, Object> apres, String cle, Object ancien, Object nouveau) {
        if (!Objects.equals(ancien, nouveau)) {
            avant.put(cle, ancien);
            apres.put(cle, nouveau);
        }
    }

    private void enregistrer(Categorie categorie) {
        try {
            depot.saveAndFlush(categorie);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        }
    }

    private void retirerFichier(String idPublic, String raison) {
        if (idPublic != null) {
            evenements.publishEvent(new MediaRetire(idPublic, TypeRessource.IMAGE, raison));
        }
    }

    private void publier(String origine) {
        evenements.publishEvent(new DonneesPubliquesModifiees(origine));
    }

    private int nombre(String requete, Long id) {
        return jdbc.sql(requete).param("id", id).query(Integer.class).single();
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Cette catégorie a été modifiée entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }

    private Detail detail(Categorie c) {
        String redirection = null;
        for (Categorie p = c.getParent(); p != null && redirection == null; p = p.getParent()) {
            if (p.isActif()) {
                redirection = "/categorie/" + p.getSlug();
            }
        }
        return new Detail(c.getId(), c.getVersion(), c.getNom(), c.getSlug(), c.getParent() == null ? null : c.getParent().getId(),
                c.getDescription(), c.getImageUrl(), c.getBanniereUrl(), c.isActif(), c.getPosition(), c.getMetaTitre(),
                c.getMetaDescription(), c.getTexteSeo(), c.getCategorieGoogle(),
                nombre("select count(*) from produit where categorie_id = :id", c.getId()), c.getEnfants().size(),
                nombre("select count(*) from definition_caracteristique where categorie_id = :id", c.getId()), redirection);
    }
}
