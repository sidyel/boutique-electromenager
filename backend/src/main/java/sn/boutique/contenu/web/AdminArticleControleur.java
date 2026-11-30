package sn.boutique.contenu.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.dto.ContenuAdmin.ApercuReponse;
import sn.boutique.contenu.dto.ContenuAdmin.ApercuRequete;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleDetail;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleLigne;
import sn.boutique.contenu.dto.ContenuAdmin.ArticleRequete;
import sn.boutique.contenu.dto.ContenuAdmin.ImageArticle;
import sn.boutique.contenu.service.ArticleAdminService;
import sn.boutique.contenu.service.ArticleAdminService.Resultat;
import sn.boutique.contenu.service.NettoyeurHtml;

/**
 * Articles de blog et guides d'achat dans le back-office, et aperçu du HTML nettoyé de l'éditeur : ADMIN et SUPER_ADMIN
 * (règles dans SecuriteConfig).
 */
@RestController
@RequiredArgsConstructor
public class AdminArticleControleur {

    private static final String BASE = "/api/admin/articles";

    private final ArticleAdminService articles;
    private final NettoyeurHtml nettoyeur;
    private final JournalAdministration journal;

    @GetMapping(BASE)
    public ResponseEntity<List<ArticleLigne>> lister() {
        return sansCache(articles.lister());
    }

    @GetMapping(BASE + "/{id}")
    public ResponseEntity<ArticleDetail> lire(@PathVariable Long id) {
        return sansCache(articles.lire(id));
    }

    /** Multipart : {@code fichier}. L'image est rattachée à l'article à l'enregistrement. */
    @PostMapping(path = BASE + "/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImageArticle envoyerImage(@RequestParam(required = false) MultipartFile fichier) {
        return articles.envoyerImage(fichier);
    }

    @Transactional
    @PostMapping(BASE)
    public ResponseEntity<ArticleDetail> creer(@Valid @RequestBody ArticleRequete requete) {
        ArticleDetail detail = articles.creer(requete);
        journal.enregistrer("ARTICLE_CREE", "Article", detail.id(), null,
                Map.of("slug", detail.slug(), "publie", detail.publie()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping(BASE + "/{id}")
    public ResponseEntity<ArticleDetail> modifier(@PathVariable Long id, @Valid @RequestBody ArticleRequete requete) {
        Resultat resultat = articles.modifier(id, requete);
        journal.enregistrer("ARTICLE_MODIFIE", "Article", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    @Transactional
    @DeleteMapping(BASE + "/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = articles.supprimer(id);
        journal.enregistrer("ARTICLE_SUPPRIME", "Article", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** HTML nettoyé tel qu'il sera enregistré et servi : l'éditeur montre ce que verra le visiteur. */
    @PostMapping("/api/admin/contenu/apercu")
    public ResponseEntity<ApercuReponse> apercu(@Valid @RequestBody ApercuRequete requete) {
        String html = nettoyeur.nettoyer(requete.html());
        return sansCache(new ApercuReponse(html == null ? "" : html, nettoyeur.texte(html).length()));
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
