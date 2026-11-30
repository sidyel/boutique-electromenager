package sn.boutique.contenu.service;

import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.catalogue.service.GestionSlugs;
import sn.boutique.contenu.depot.ArticleDepot;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleDetail;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleLigne;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleRequete;
import sn.boutique.contenu.dto.ContenuAdmin.ImageArticle;
import sn.boutique.contenu.dto.ContenuAdmin.ProduitLie;
import sn.boutique.contenu.modele.Article;
import sn.boutique.media.EnvoiImages;
import sn.boutique.media.EnvoiImages.ImageEnvoyee;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.media.UsageImage;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;

/**
 * Articles de blog et guides d'achat du back-office (6f-2) : titre, adresse (ancienne adresse gardée : 301), extrait, contenu
 * nettoyé côté serveur, image de couverture, catégorie et produits liés (maillage interne), publication, aperçu Google.
 * <p>
 * Un article publié a un contenu. La date de première publication est conservée lors d'une republication. Une image de
 * couverture remplacée ou une suppression libère le fichier après la validation de la transaction.
 */
@Service
@RequiredArgsConstructor
public class ArticleAdminService {

    private static final int LONGUEUR_SLUG = 180;
    private static final String AUTEUR_PAR_DEFAUT = "La rédaction";

    public record Resultat(ArticleDetail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final ArticleDepot depot;
    private final CategorieDepot categorieDepot;
    private final ProduitDepot produitDepot;
    private final HistoriqueSlugDepot historiqueDepot;
    private final GestionSlugs slugs;
    private final NettoyeurHtml nettoyeur;
    private final EnvoiImages envoiImages;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public List<ArticleLigne> lister() {
        return depot.findAll().stream()
                .sorted(Comparator.comparing(Article::getDateModification).reversed())
                .map(a -> new ArticleLigne(a.getId(), a.getSlug(), a.getTitre(), a.isPublie(), a.getDatePublication(),
                        a.getNomAuteur(), a.getCategorie() == null ? null : a.getCategorie().getNom(), etat(a), a.getDateModification()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ArticleDetail lire(Long id) {
        return detail(trouver(id));
    }

    public ImageArticle envoyerImage(MultipartFile fichier) {
        ImageEnvoyee image = envoiImages.envoyer(fichier, UsageImage.ARTICLE, "article-couverture");
        return new ImageArticle(image.idPublic(), image.url(), image.largeur() == null ? 0 : image.largeur(),
                image.hauteur() == null ? 0 : image.hauteur());
    }

    @Transactional
    public ArticleDetail creer(ArticleRequete requete) {
        String slug = slugDe(requete, null);
        verifierSlug(slug, null);
        String contenu = nettoyeur.nettoyer(requete.contenu());
        verifierPublication(requete, contenu);
        Article a = new Article(requete.titre().strip(), slug, nomAuteur(requete));
        appliquer(a, requete, contenu);
        enregistrer(a);
        publier("création de l'article " + slug);
        return detail(a);
    }

    @Transactional
    public Resultat modifier(Long id, ArticleRequete requete) {
        Article a = trouver(id);
        if (requete.version() == null || requete.version() != a.getVersion()) {
            throw conflitConcurrent();
        }
        String slug = slugDe(requete, a.getSlug());
        verifierSlug(slug, id);
        String contenu = nettoyeur.nettoyer(requete.contenu());
        verifierPublication(requete, contenu);
        Map<String, Object> avant = instantane(a);
        String ancienSlug = a.getSlug();
        String ancienneCouverture = a.getImageCouvertureIdPublic();
        a.setSlug(slug);
        a.setTitre(requete.titre().strip());
        a.setNomAuteur(nomAuteur(requete));
        appliquer(a, requete, contenu);
        enregistrer(a);
        if (!ancienSlug.equals(slug)) {
            slugs.enregistrerChangement(TypeEntiteSlug.ARTICLE, id, ancienSlug, slug);
        }
        retirerSiRemplacee(ancienneCouverture, a.getImageCouvertureIdPublic(), "couverture remplacée (article " + id + ")");
        Map<String, Object> apres = instantane(a);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, cle.equals("contenu") ? "(" + longueur(avant.get(cle)) + " caractères)" : avant.get(cle));
                apresChange.put(cle, cle.equals("contenu") ? "(" + longueur(valeur) + " caractères)" : valeur);
            }
        });
        publier("article " + slug);
        return new Resultat(detail(a), avantChange, apresChange);
    }

    @Transactional
    public Map<String, Object> supprimer(Long id) {
        Article a = trouver(id);
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("slug", a.getSlug());
        resume.put("titre", a.getTitre());
        resume.put("publie", a.isPublie());
        depot.delete(a);
        depot.flush();
        historiqueDepot.deleteByTypeEntiteAndEntiteId(TypeEntiteSlug.ARTICLE, id);
        retirerSiRemplacee(a.getImageCouvertureIdPublic(), null, "article " + id + " supprimé");
        publier("suppression de l'article " + resume.get("slug"));
        return resume;
    }

    // ------------------------------------------------------------------------------------------------ aides

    private String slugDe(ArticleRequete requete, String courant) {
        if (requete.slug() != null && !requete.slug().isBlank()) {
            return requete.slug();
        }
        return courant != null ? courant : Slugs.depuis(requete.titre(), LONGUEUR_SLUG);
    }

    private void verifierSlug(String slug, Long id) {
        if (slug == null || !Slugs.valide(slug) || slug.length() > 220) {
            throw new RegleMetierException("SLUG_INVALIDE", "L'adresse doit être en minuscules, chiffres et tirets.");
        }
        Optional<Long> courant = depot.findBySlug(slug).map(Article::getId);
        slugs.verifierLibre(TypeEntiteSlug.ARTICLE, slug, id, courant, "un autre article");
    }

    private static void verifierPublication(ArticleRequete requete, String contenu) {
        if (requete.publie() && contenu == null) {
            throw new RegleMetierException("CONTENU_REQUIS", "Un article publié doit avoir un contenu.");
        }
    }

    private void appliquer(Article a, ArticleRequete r, String contenu) {
        a.setExtrait(vide(r.extrait()));
        a.setContenu(contenu);
        a.setImageCouverture(vide(r.imageCouverture()));
        a.setImageCouvertureIdPublic(r.imageCouverture() == null || r.imageCouverture().isBlank() ? null : vide(r.imageCouvertureIdPublic()));
        a.setMetaTitre(vide(r.metaTitre()));
        a.setMetaDescription(vide(r.metaDescription()));
        Categorie categorie = null;
        if (r.categorieId() != null) {
            categorie = categorieDepot.findById(r.categorieId())
                    .orElseThrow(() -> new RegleMetierException("CATEGORIE_INCONNUE", "La catégorie désignée n'existe pas."));
        }
        a.setCategorie(categorie);
        List<Long> ids = r.produitIds() == null ? List.of() : r.produitIds().stream().distinct().toList();
        Map<Long, Produit> trouves = new LinkedHashMap<>();
        produitDepot.findAllById(ids).forEach(p -> trouves.put(p.getId(), p));
        for (Long idProduit : ids) {
            if (!trouves.containsKey(idProduit)) {
                throw new RegleMetierException("PRODUIT_INCONNU", "Le produit n° " + idProduit + " n'existe pas.");
            }
        }
        List<Long> actuels = a.getProduitsLies().stream().map(Produit::getId).toList();
        if (!actuels.equals(ids)) {
            a.getProduitsLies().clear();
            ids.forEach(idProduit -> a.getProduitsLies().add(trouves.get(idProduit)));
        }
        if (r.publie()) {
            a.publier(horloge.instant());
        } else {
            a.depublier();
        }
    }

    private void retirerSiRemplacee(String ancien, String nouveau, String raison) {
        if (ancien != null && !ancien.equals(nouveau)) {
            evenements.publishEvent(new MediaRetire(ancien, TypeRessource.IMAGE, raison));
        }
    }

    private static String nomAuteur(ArticleRequete r) {
        return r.nomAuteur() == null || r.nomAuteur().isBlank() ? AUTEUR_PAR_DEFAUT : r.nomAuteur().strip();
    }

    private static ArticleDetail detail(Article a) {
        List<ProduitLie> produits = a.getProduitsLies().stream().map(p -> new ProduitLie(p.getId(), p.getSlug(), p.getNom())).toList();
        return new ArticleDetail(a.getId(), a.getVersion(), a.getSlug(), a.getTitre(), a.getExtrait(), a.getContenu(),
                a.getImageCouverture(), a.getImageCouvertureIdPublic(), a.getCategorie() == null ? null : a.getCategorie().getId(),
                a.getCategorie() == null ? null : a.getCategorie().getNom(), produits, a.getNomAuteur(), a.isPublie(),
                a.getDatePublication(), a.getMetaTitre(), a.getMetaDescription(), etat(a), a.getDateModification());
    }

    private static String etat(Article a) {
        return a.isPublie() ? "PUBLIE" : "BROUILLON";
    }

    private static Map<String, Object> instantane(Article a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slug", a.getSlug());
        m.put("titre", a.getTitre());
        m.put("extrait", a.getExtrait());
        m.put("contenu", a.getContenu());
        m.put("imageCouverture", a.getImageCouverture());
        m.put("categorieId", a.getCategorie() == null ? null : a.getCategorie().getId());
        m.put("produitIds", a.getProduitsLies().stream().map(Produit::getId).toList());
        m.put("nomAuteur", a.getNomAuteur());
        m.put("publie", a.isPublie());
        m.put("metaTitre", a.getMetaTitre());
        m.put("metaDescription", a.getMetaDescription());
        return m;
    }

    private static int longueur(Object texte) {
        return texte == null ? 0 : texte.toString().length();
    }

    private Article trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Article", String.valueOf(id)));
    }

    private void enregistrer(Article a) {
        try {
            depot.saveAndFlush(a);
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
                "Cet article a été modifié entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
