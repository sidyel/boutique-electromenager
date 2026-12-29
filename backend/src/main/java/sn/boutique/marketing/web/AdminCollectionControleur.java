package sn.boutique.marketing.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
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
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.marketing.dto.CollectionAdmin.Detail;
import sn.boutique.marketing.dto.CollectionAdmin.Ligne;
import sn.boutique.marketing.dto.CollectionAdmin.ProduitRecherche;
import sn.boutique.marketing.dto.CollectionAdmin.Requete;
import sn.boutique.marketing.service.CollectionAdminService;
import sn.boutique.marketing.service.CollectionAdminService.Resultat;

/** Collections dans le back-office : administration seulement (règles dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/collections")
@RequiredArgsConstructor
public class AdminCollectionControleur {

    private final CollectionAdminService collections;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Ligne>> lister() {
        return sansCache(collections.lister());
    }

    /** Produits à proposer à l'ajout (actifs, non retirés) : 20 au plus. */
    @GetMapping("/produits")
    public ResponseEntity<List<ProduitRecherche>> produits(@RequestParam(required = false) String q) {
        return sansCache(collections.rechercherProduits(q));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(collections.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@Valid @RequestBody Requete requete) {
        Detail detail = collections.creer(requete);
        journal.enregistrer("COLLECTION_CREEE", "Collection", detail.id(), null,
                Map.of("slug", detail.slug(), "produits", detail.produits().size()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id, @Valid @RequestBody Requete requete,
                                           @RequestParam(defaultValue = "false") boolean confirmerRenommage) {
        Resultat resultat = collections.modifier(id, requete, confirmerRenommage);
        journal.enregistrer("COLLECTION_MODIFIEE", "Collection", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = collections.supprimer(id);
        journal.enregistrer("COLLECTION_SUPPRIMEE", "Collection", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
