package sn.boutique.catalogue.web;

import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.catalogue.dto.ModificationVarianteRequete;
import sn.boutique.catalogue.dto.ProduitAdminResumeReponse;
import sn.boutique.catalogue.service.VarianteAdminService;

/** Variantes dans le back-office. Réservé à ADMIN et SUPER_ADMIN (règle dans SecuriteConfig). */
@RestController
@RequestMapping("/api/admin/variantes")
@RequiredArgsConstructor
public class AdminVarianteControleur {

    private final VarianteAdminService varianteAdminService;
    private final JournalAdministration journal;

    /** Exemple : {@code {"prix": 429000, "prixBarre": null}} retire le prix barré et baisse le prix. */
    @Transactional
    @PatchMapping("/{id}")
    public ProduitAdminResumeReponse modifier(@PathVariable Long id, @Valid @RequestBody ModificationVarianteRequete requete) {
        ProduitAdminResumeReponse reponse = varianteAdminService.modifier(id, requete);
        journal.enregistrer("VARIANTE_MODIFIEE", "VarianteProduit", id, null, Map.of("champs", requete.toString()));
        return reponse;
    }

    /**
     * Suppression définitive d'une seule variante jamais utilisée (ni commandée, ni en stock, ni dans un devis, un pack
     * ou un panier récent ; jamais la dernière du produit). Code d'authentification demandé, sauf contrôles de connexion
     * coupés en local. Les photos liées restent sur le produit.
     */
    @Transactional
    @ReauthentificationRequise
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = varianteAdminService.supprimer(id);
        journal.enregistrer("VARIANTE_SUPPRIMEE", "VarianteProduit", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
