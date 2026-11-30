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
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.marketing.dto.CodePromoAdmin.Detail;
import sn.boutique.marketing.dto.CodePromoAdmin.Ligne;
import sn.boutique.marketing.dto.CodePromoAdmin.Requete;
import sn.boutique.marketing.service.CodePromoAdminService;
import sn.boutique.marketing.service.CodePromoAdminService.Resultat;

/** Codes promo dans le back-office : ADMIN et SUPER_ADMIN (règle dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/codes-promo")
@RequiredArgsConstructor
public class AdminCodePromoControleur {

    private final CodePromoAdminService codes;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Ligne>> lister() {
        return sansCache(codes.lister());
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(codes.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@Valid @RequestBody Requete requete) {
        Detail detail = codes.creer(requete);
        journal.enregistrer("CODE_PROMO_CREE", "CodePromo", detail.id(), null,
                Map.of("code", detail.code(), "type", detail.type().name(), "valeur", detail.valeur()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id, @Valid @RequestBody Requete requete) {
        Resultat resultat = codes.modifier(id, requete);
        journal.enregistrer("CODE_PROMO_MODIFIE", "CodePromo", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    /** 409 {@code CODE_UTILISE} si le code a déjà servi : il se désactive. */
    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = codes.supprimer(id);
        journal.enregistrer("CODE_PROMO_SUPPRIME", "CodePromo", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
