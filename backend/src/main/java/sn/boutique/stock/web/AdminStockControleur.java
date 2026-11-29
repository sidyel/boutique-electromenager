package sn.boutique.stock.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.stock.dto.StockAdmin.AjustementRequete;
import sn.boutique.stock.dto.StockAdmin.InventaireRequete;
import sn.boutique.stock.dto.StockAdmin.Ligne;
import sn.boutique.stock.dto.StockAdmin.Page;
import sn.boutique.stock.dto.StockAdmin.PageMouvements;
import sn.boutique.stock.dto.StockAdmin.ReceptionRequete;
import sn.boutique.stock.dto.StockAdmin.Resultat;
import sn.boutique.stock.dto.StockAdmin.SeuilRequete;
import sn.boutique.stock.service.StockAdminService;

/**
 * Stock dans le back-office : gestion du stock et administration (règles dans SecuriteConfig). Pas de saisie directe de
 * la quantité : tout passe par un mouvement (réception, ajustement motivé, inventaire). Réponses {@code no-store}.
 */
@RestController
@RequestMapping("/api/admin/stock")
@RequiredArgsConstructor
public class AdminStockControleur {

    private final StockAdminService stock;
    private final JournalAdministration journal;

    /** Liste paginée ; {@code filtre} : tous, faible (sous le seuil, ruptures comprises) ou rupture. */
    @GetMapping
    public ResponseEntity<Page> lister(@RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "tous") String filtre,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "30") int taille) {
        return sansCache(stock.lister(q, filtre, page, taille));
    }

    /** Lecture d'un code-barres (EAN/GTIN) ou d'un SKU : les variantes concernées (0, 1 ou plusieurs). */
    @GetMapping("/code/{code}")
    public ResponseEntity<List<Ligne>> parCode(@PathVariable String code) {
        return sansCache(stock.chercherParCode(code));
    }

    @GetMapping("/{varianteId}")
    public ResponseEntity<Ligne> lire(@PathVariable long varianteId) {
        return sansCache(stock.lire(varianteId));
    }

    @GetMapping("/{varianteId}/mouvements")
    public ResponseEntity<PageMouvements> mouvements(@PathVariable long varianteId,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int taille) {
        return sansCache(stock.mouvements(varianteId, page, taille));
    }

    @Transactional
    @PostMapping("/{varianteId}/reception")
    public ResponseEntity<Resultat> receptionner(@PathVariable long varianteId, @Valid @RequestBody ReceptionRequete requete) {
        Resultat resultat = stock.receptionner(varianteId, requete.quantite(), requete.reference());
        journal.enregistrer("STOCK_RECEPTION", "VarianteProduit", varianteId, null,
                Map.of("quantite", requete.quantite(), "stockApres", resultat.ligne().stock()));
        return sansCache(resultat);
    }

    @Transactional
    @PostMapping("/{varianteId}/ajustement")
    public ResponseEntity<Resultat> ajuster(@PathVariable long varianteId, @Valid @RequestBody AjustementRequete requete) {
        Resultat resultat = stock.ajuster(varianteId, requete.variation(), requete.motif());
        journal.enregistrer("STOCK_AJUSTEMENT", "VarianteProduit", varianteId, null,
                Map.of("variation", requete.variation(), "motif", requete.motif().strip(), "stockApres", resultat.ligne().stock()));
        return sansCache(resultat);
    }

    @Transactional
    @PostMapping("/{varianteId}/inventaire")
    public ResponseEntity<Resultat> inventorier(@PathVariable long varianteId, @Valid @RequestBody InventaireRequete requete) {
        Resultat resultat = stock.inventorier(varianteId, requete.quantiteComptee(), requete.motif());
        journal.enregistrer("STOCK_INVENTAIRE", "VarianteProduit", varianteId, null,
                Map.of("compte", requete.quantiteComptee(), "variation", resultat.variation(), "stockApres", resultat.ligne().stock()));
        return sansCache(resultat);
    }

    @Transactional
    @PutMapping("/{varianteId}/seuil")
    public ResponseEntity<Ligne> definirSeuil(@PathVariable long varianteId, @Valid @RequestBody SeuilRequete requete) {
        Map<String, Object> changement = stock.definirSeuil(varianteId, requete.seuilAlerte());
        journal.enregistrer("STOCK_SEUIL", "VarianteProduit", varianteId, Map.of("seuilAlerte", changement.get("seuilAlerte")),
                Map.of("seuilAlerte", changement.get("nouveau")));
        return sansCache(stock.lire(varianteId));
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
