package sn.boutique.contenu.web;

import java.time.Instant;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.contenu.depot.ArticleDepot;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.modele.Article;
import sn.boutique.contenu.modele.PageStatique;
import sn.boutique.contenu.service.CalculateurService;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Pages de contenu fixe et articles publiés, pour le site public. Une page en brouillon ou un article non publié répond 404
 * (le serveur SSR demande ensuite {@code /api/redirections} : un ancien slug répond 301). Le HTML servi est celui déjà
 * nettoyé à l'enregistrement.
 */
@RestController
@RequiredArgsConstructor
public class ContenuPublicControleur {

    private final PageStatiqueDepot pages;
    private final ArticleDepot articles;
    private final CalculateurService calculateur;

    public record PageReponse(String slug, String titre, String contenu, String metaTitre, String metaDescription,
                              Instant dateModification) {
    }

    public record ProduitLieReponse(String slug, String nom) {
    }

    public record CategorieLieeReponse(String slug, String nom) {
    }

    public record ArticleReponse(String slug, String titre, String extrait, String contenu, String imageCouverture,
                                 String nomAuteur, CategorieLieeReponse categorie, List<ProduitLieReponse> produits,
                                 Instant datePublication, Instant dateModification, String metaTitre, String metaDescription,
                                 String canonique) {
    }

    @GetMapping("/api/pages/{slug}")
    @Transactional(readOnly = true)
    public ResponseEntity<PageReponse> page(@PathVariable String slug) {
        PageStatique p = pages.findBySlug(slug).filter(PageStatique::isPubliee)
                .orElseThrow(() -> new RessourceIntrouvableException("Page", slug));
        return ResponseEntity.ok().cacheControl(CacheControl.noCache())
                .body(new PageReponse(p.getSlug(), p.getTitre(), p.getContenu(), p.getMetaTitre(), p.getMetaDescription(),
                        p.getDateModification()));
    }

    @GetMapping("/api/articles/{slug}")
    @Transactional(readOnly = true)
    public ResponseEntity<ArticleReponse> article(@PathVariable String slug) {
        Article a = articles.findBySlugAndPublieTrue(slug).orElseThrow(() -> new RessourceIntrouvableException("Article", slug));
        List<ProduitLieReponse> produits = a.getProduitsLies().stream()
                .filter(p -> p.isActif() && p.getDateRetrait() == null)
                .map(p -> new ProduitLieReponse(p.getSlug(), p.getNom())).toList();
        CategorieLieeReponse categorie = a.getCategorie() == null || !a.getCategorie().isActif() ? null
                : new CategorieLieeReponse(a.getCategorie().getSlug(), a.getCategorie().getNom());
        return ResponseEntity.ok().cacheControl(CacheControl.noCache())
                .body(new ArticleReponse(a.getSlug(), a.getTitre(), a.getExtrait(), a.getContenu(), a.getImageCouverture(),
                        a.getNomAuteur(), categorie, produits, a.getDatePublication(), a.getDateModification(),
                        a.getMetaTitre(), a.getMetaDescription(), canonique(a)));
    }

    /**
     * Le guide affiché sous le calculateur garde son adresse mais n'est pas la page à indexer : sa canonique pointe
     * vers le calculateur (ADR 0015). Vide pour tout autre article : la canonique est alors sa propre adresse.
     */
    private String canonique(Article a) {
        return a.getSlug().equals(calculateur.lire().articleGuide()) ? CalculateurService.CHEMIN_PUBLIC : null;
    }
}
