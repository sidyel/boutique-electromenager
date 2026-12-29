package sn.boutique.catalogue.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.dto.CategorieAdmin.Detail;
import sn.boutique.catalogue.dto.CategorieAdmin.Noeud;
import sn.boutique.catalogue.dto.CategorieAdmin.OrdreRequete;
import sn.boutique.catalogue.dto.CategorieAdmin.Requete;
import sn.boutique.catalogue.service.CategorieAdminService;
import sn.boutique.catalogue.service.CategorieAdminService.Resultat;

/** Catégories dans le back-office : administration seulement (règles dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/categories")
@RequiredArgsConstructor
public class AdminCategorieControleur {

    private final CategorieAdminService categories;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Noeud>> arbre() {
        return sansCache(categories.arbre());
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(categories.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@Valid @RequestBody Requete requete,
                                        @RequestParam(defaultValue = "false") boolean recupererAdresse) {
        Detail detail = categories.creer(requete, recupererAdresse);
        journal.enregistrer("CATEGORIE_CREEE", "Categorie", detail.id(), null,
                Map.of("nom", detail.nom(), "slug", detail.slug(), "actif", detail.actif()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id, @Valid @RequestBody Requete requete,
                                           @RequestParam(defaultValue = "false") boolean confirmerRenommage,
                                           @RequestParam(defaultValue = "false") boolean recupererAdresse) {
        Resultat resultat = categories.modifier(id, requete, confirmerRenommage, recupererAdresse);
        journal.enregistrer("CATEGORIE_MODIFIEE", "Categorie", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    /** Nouvel ordre des catégories d'un même niveau (glisser-déposer ou boutons monter/descendre). */
    @Transactional
    @PostMapping("/ordre")
    public ResponseEntity<List<Noeud>> ordonner(@Valid @RequestBody OrdreRequete requete) {
        List<Noeud> arbre = categories.ordonner(requete);
        journal.enregistrer("CATEGORIES_ORDONNEES", "Categorie", requete.parentId() == null ? "racine" : requete.parentId(),
                null, Map.of("ordre", requete.ids()));
        return sansCache(arbre);
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = categories.supprimer(id);
        journal.enregistrer("CATEGORIE_SUPPRIMEE", "Categorie", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Detail> remplacerImage(@PathVariable Long id, @RequestParam("fichier") MultipartFile fichier) {
        return sansCache(categories.remplacerImage(id, fichier, false));
    }

    @PostMapping(value = "/{id}/banniere", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Detail> remplacerBanniere(@PathVariable Long id, @RequestParam("fichier") MultipartFile fichier) {
        return sansCache(categories.remplacerImage(id, fichier, true));
    }

    @DeleteMapping("/{id}/image")
    public ResponseEntity<Detail> retirerImage(@PathVariable Long id) {
        return sansCache(categories.retirerImage(id, false));
    }

    @DeleteMapping("/{id}/banniere")
    public ResponseEntity<Detail> retirerBanniere(@PathVariable Long id) {
        return sansCache(categories.retirerImage(id, true));
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
