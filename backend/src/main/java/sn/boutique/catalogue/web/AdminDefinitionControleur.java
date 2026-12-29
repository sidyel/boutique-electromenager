package sn.boutique.catalogue.web;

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
import sn.boutique.catalogue.dto.DefinitionAdmin.Ligne;
import sn.boutique.catalogue.dto.DefinitionAdmin.OrdreRequete;
import sn.boutique.catalogue.dto.DefinitionAdmin.Requete;
import sn.boutique.catalogue.service.DefinitionAdminService;
import sn.boutique.catalogue.service.DefinitionAdminService.Resultat;

/**
 * Définitions de caractéristiques techniques dans le back-office : administration seulement (règles dans SecuriteConfig).
 * Réponses {@code no-store}.
 */
@RestController
@RequestMapping("/api/admin/definitions-caracteristiques")
@RequiredArgsConstructor
public class AdminDefinitionControleur {

    private final DefinitionAdminService definitions;
    private final JournalAdministration journal;

    /** Définitions d'une catégorie, héritées des catégories parentes comprises. */
    @GetMapping
    public ResponseEntity<List<Ligne>> lister(@RequestParam Long categorieId) {
        return sansCache(definitions.lister(categorieId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Ligne> lire(@PathVariable Long id) {
        return sansCache(definitions.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Ligne> creer(@Valid @RequestBody Requete requete) {
        Ligne ligne = definitions.creer(requete);
        journal.enregistrer("DEFINITION_CREEE", "DefinitionCaracteristique", ligne.id(), null,
                Map.of("cle", ligne.cle(), "categorieId", ligne.categorieId(), "type", ligne.type().name()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(ligne);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Ligne> modifier(@PathVariable Long id, @Valid @RequestBody Requete requete,
                                          @RequestParam(defaultValue = "false") boolean confirmerRenommage) {
        Resultat resultat = definitions.modifier(id, requete, confirmerRenommage);
        journal.enregistrer("DEFINITION_MODIFIEE", "DefinitionCaracteristique", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.ligne());
    }

    @Transactional
    @PostMapping("/ordre")
    public ResponseEntity<List<Ligne>> ordonner(@Valid @RequestBody OrdreRequete requete) {
        List<Ligne> lignes = definitions.ordonner(requete);
        journal.enregistrer("DEFINITIONS_ORDONNEES", "Categorie", requete.categorieId(), null, Map.of("ordre", requete.ids()));
        return sansCache(lignes);
    }

    /**
     * Suppression. Si des valeurs existent, {@code valeurs} doit reprendre le nombre annoncé par l'avertissement
     * (sinon 409 {@code CONFIRMATION_REQUISE}).
     */
    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id, @RequestParam(required = false) Integer valeurs) {
        Map<String, Object> resume = definitions.supprimer(id, valeurs);
        journal.enregistrer("DEFINITION_SUPPRIMEE", "DefinitionCaracteristique", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
