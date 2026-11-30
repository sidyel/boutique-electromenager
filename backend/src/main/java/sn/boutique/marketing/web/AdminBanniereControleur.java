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
import sn.boutique.marketing.dto.BanniereAdmin.Detail;
import sn.boutique.marketing.dto.BanniereAdmin.Ligne;
import sn.boutique.marketing.dto.BanniereAdmin.Requete;
import sn.boutique.marketing.service.BanniereAdminService;
import sn.boutique.marketing.service.BanniereAdminService.Resultat;

/**
 * Bannières dans le back-office : ADMIN et SUPER_ADMIN (règle dans SecuriteConfig). L'envoi des images est dans
 * {@link AdminBanniereImageControleur}. {@code confirmer=true} : « Enregistrer quand même » après un avertissement.
 */
@RestController
@RequestMapping("/api/admin/bannieres")
@RequiredArgsConstructor
public class AdminBanniereControleur {

    private final BanniereAdminService bannieres;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Ligne>> lister() {
        return sansCache(bannieres.lister());
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(bannieres.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@RequestParam(defaultValue = "false") boolean confirmer,
                                        @Valid @RequestBody Requete requete) {
        Detail detail = bannieres.creer(requete, confirmer);
        journal.enregistrer("BANNIERE_CREEE", "Banniere", detail.id(), null,
                Map.of("emplacement", detail.emplacement().name(), "titre", String.valueOf(detail.titre())));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean confirmer,
                                           @Valid @RequestBody Requete requete) {
        Resultat resultat = bannieres.modifier(id, requete, confirmer);
        journal.enregistrer("BANNIERE_MODIFIEE", "Banniere", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = bannieres.supprimer(id);
        journal.enregistrer("BANNIERE_SUPPRIMEE", "Banniere", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
