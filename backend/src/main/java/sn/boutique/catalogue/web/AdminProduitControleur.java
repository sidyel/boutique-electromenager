package sn.boutique.catalogue.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.catalogue.dto.ProduitAdmin.ApercuRetrait;
import sn.boutique.catalogue.dto.ProduitAdmin.Definition;
import sn.boutique.catalogue.dto.ProduitAdmin.Detail;
import sn.boutique.catalogue.dto.ProduitAdmin.DuplicationRequete;
import sn.boutique.catalogue.dto.ProduitAdmin.Page;
import sn.boutique.catalogue.dto.ProduitAdmin.Referentiel;
import sn.boutique.catalogue.dto.ProduitAdmin.Remplacant;
import sn.boutique.catalogue.dto.ProduitAdmin.RetraitRequete;
import sn.boutique.catalogue.dto.ProduitAdminResumeReponse;
import sn.boutique.catalogue.service.ProduitAdminService;
import sn.boutique.catalogue.service.ProduitAdminService.Resultat;
import sn.boutique.catalogue.service.VarianteAdminService;
import tools.jackson.databind.JsonNode;

/**
 * Produits dans le back-office. GESTIONNAIRE_STOCK, ADMIN et SUPER_ADMIN peuvent lire et modifier les fiches ; le prix, la
 * publication des variantes, la création de variante, le retrait et la suppression sont réservés à l'administration (règles
 * dans SecuriteConfig, et contrôle du rôle dans {@link VarianteAdminService#mettreAJour} pour le prix). Réponses {@code no-store}.
 */
@RestController
@RequestMapping("/api/admin/produits")
@RequiredArgsConstructor
public class AdminProduitControleur {

    private final ProduitAdminService produits;
    private final sn.boutique.catalogue.service.PublicationGroupeeService publicationGroupee;
    private final VarianteAdminService variantes;
    private final JournalAdministration journal;
    private final sn.boutique.catalogue.service.ImportCatalogueService importCatalogue;
    private final sn.boutique.catalogue.service.ExportCatalogueService exportCatalogue;
    private final sn.boutique.administration.securite.ReauthentificationService reauthentification;
    private final sn.boutique.catalogue.service.ReferenceProduitAdminService references;

    @GetMapping
    public ResponseEntity<Page> lister(@RequestParam(required = false) String q,
                                       @RequestParam(required = false) Long categorieId,
                                       @RequestParam(required = false) Long marqueId,
                                       @RequestParam(required = false) String statut,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "25") int taille) {
        return sansCache(produits.lister(q, categorieId, marqueId, statut, page, taille));
    }

    /**
     * Produit désigné exactement par le SKU d'une variante ou par son slug (casse ignorée) : 404 si aucun, 409
     * {@code REFERENCE_AMBIGUE} si la valeur désigne deux produits. Mêmes droits que l'envoi des photos.
     */
    @GetMapping("/par-reference")
    public ResponseEntity<sn.boutique.catalogue.dto.ReferenceProduitAdmin> parReference(@RequestParam String valeur) {
        return sansCache(references.trouver(valeur));
    }

    @GetMapping("/referentiel")
    public ResponseEntity<Referentiel> referentiel() {
        return sansCache(produits.referentiel());
    }

    @GetMapping("/definitions")
    public ResponseEntity<List<Definition>> definitions(@RequestParam Long categorieId) {
        return sansCache(produits.definitions(categorieId));
    }

    /** Export CSV du catalogue (une ligne par variante), rechargeable par l'import. */
    @GetMapping("/export.csv")
    public ResponseEntity<byte[]> exporter() {
        byte[] octets = exportCatalogue.exporter();
        journal.enregistrer("CATALOGUE_EXPORTE", "Produit", null, null, Map.of("octets", octets.length));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "attachment; filename=\"catalogue.csv\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("text/csv; charset=UTF-8")).body(octets);
    }

    /** Aperçu d'un import : rien n'est écrit. */
    @PostMapping("/import/apercu")
    public ResponseEntity<sn.boutique.catalogue.service.ImportCatalogueService.Rapport> apercu(
            Authentication authentification, @RequestParam("fichier") org.springframework.web.multipart.MultipartFile fichier)
            throws java.io.IOException {
        return sansCache(importCatalogue.traiter(fichier.getBytes(), false, null, estAdministration(authentification)));
    }

    /** Application d'un import : même fichier que l'aperçu (empreinte vérifiée), une transaction par produit. */
    @PostMapping("/import/appliquer")
    public ResponseEntity<sn.boutique.catalogue.service.ImportCatalogueService.Rapport> appliquer(
            Authentication authentification, @RequestParam("fichier") org.springframework.web.multipart.MultipartFile fichier,
            @RequestParam("empreinte") String empreinte) throws java.io.IOException {
        byte[] contenu = fichier.getBytes();
        boolean administration = estAdministration(authentification);
        // Un code TOTP récent est exigé seulement si l'import touche un prix, un prix barré ou l'activation d'une variante.
        // Le contrôle se fait avant toute écriture, sur un aperçu du même fichier.
        var apercu = importCatalogue.traiter(contenu, false, null, administration);
        if (sn.boutique.catalogue.service.ImportCatalogueService.toucheLesPrixOuLaPublication(apercu)
                && !reauthentificationValide(authentification)) {
            journal.enregistrer("REAUTHENTIFICATION_MANQUANTE", "Produit", null, null,
                    Map.of("route", "POST /api/admin/produits/import/appliquer"));
            throw new sn.boutique.administration.securite.ReauthentificationRequiseException(
                    "import de prix ou de publication sans réauthentification");
        }
        var rapport = importCatalogue.traiter(contenu, true, empreinte, administration);
        journal.enregistrer("CATALOGUE_IMPORTE", "Produit", null, null, Map.of("empreinte", rapport.empreinte(),
                "lignes", rapport.lignes(), "creees", rapport.creees(), "modifiees", rapport.modifiees(),
                "inchangees", rapport.inchangees(), "erreurs", rapport.erreurs()));
        return sansCache(rapport);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(produits.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@Valid @RequestBody sn.boutique.catalogue.dto.ProduitAdmin.Requete requete) {
        Resultat resultat = produits.creer(requete);
        journal.enregistrer("PRODUIT_CREE", "Produit", resultat.detail().id(), null, resultat.apres());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(resultat.detail());
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id,
                                           @Valid @RequestBody sn.boutique.catalogue.dto.ProduitAdmin.Requete requete) {
        Resultat resultat = produits.modifier(id, requete);
        journal.enregistrer("PRODUIT_MODIFIE", "Produit", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    /** Ce que ferait la publication (ou le masquage) de la sélection : rien n'est modifié. Administration seulement. */
    @PostMapping("/publication-groupee/apercu")
    public ResponseEntity<sn.boutique.catalogue.dto.PublicationGroupee.Rapport> apercuPublicationGroupee(
            @Valid @RequestBody sn.boutique.catalogue.dto.PublicationGroupee.Requete requete) {
        return sansCache(publicationGroupee.apercu(requete));
    }

    /** Publie (ou masque) la sélection, produit par produit (200 au plus). Administration seulement. */
    @PostMapping("/publication-groupee")
    public ResponseEntity<sn.boutique.catalogue.dto.PublicationGroupee.Rapport> publicationGroupee(
            @Valid @RequestBody sn.boutique.catalogue.dto.PublicationGroupee.Requete requete) {
        return sansCache(publicationGroupee.appliquer(requete));
    }

    @Transactional
    @PostMapping("/{id}/publier")
    public ResponseEntity<Detail> publier(@PathVariable Long id) {
        Detail detail = produits.publier(id);
        journal.enregistrer("PRODUIT_PUBLIE", "Produit", id, Map.of("actif", false), Map.of("actif", true));
        return sansCache(detail);
    }

    @Transactional
    @PostMapping("/{id}/masquer")
    public ResponseEntity<Detail> masquer(@PathVariable Long id) {
        Detail detail = produits.masquer(id);
        journal.enregistrer("PRODUIT_MASQUE", "Produit", id, Map.of("actif", true), Map.of("actif", false));
        return sansCache(detail);
    }

    /** Produits publiés qui peuvent remplacer celui-ci (recherche par nom, slug ou SKU) : administration seulement. */
    @GetMapping("/{id}/remplacants")
    public ResponseEntity<List<Remplacant>> remplacants(@PathVariable Long id, @RequestParam(required = false) String q) {
        return sansCache(produits.rechercherRemplacants(id, q));
    }

    /** Ce que le retrait donnera sur le site (301 ou 410), sans rien enregistrer : administration seulement. */
    @GetMapping("/{id}/retrait/apercu")
    public ResponseEntity<ApercuRetrait> apercuRetrait(@PathVariable Long id,
                                                       @RequestParam(required = false) Long remplacantId) {
        return sansCache(produits.apercuRetrait(id, remplacantId));
    }

    @Transactional
    @PostMapping("/{id}/retirer")
    public ResponseEntity<Detail> retirer(@PathVariable Long id, @RequestBody(required = false) RetraitRequete requete) {
        Detail detail = produits.retirer(id, requete == null ? null : requete.remplacantId());
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("retire", true);
        apres.put("remplacantId", detail.remplacantId());
        journal.enregistrer("PRODUIT_RETIRE", "Produit", id, null, apres);
        return sansCache(detail);
    }

    /** Suppression définitive d'un produit jamais commandé : code d'authentification demandé. */
    @Transactional
    @ReauthentificationRequise
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = produits.supprimer(id);
        journal.enregistrer("PRODUIT_SUPPRIME", "Produit", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @Transactional
    @PostMapping("/{id}/dupliquer")
    public ResponseEntity<Detail> dupliquer(@PathVariable Long id, @Valid @RequestBody DuplicationRequete requete) {
        Detail detail = produits.dupliquer(id, requete);
        journal.enregistrer("PRODUIT_DUPLIQUE", "Produit", detail.id(), Map.of("sourceId", id),
                Map.of("slug", detail.slug(), "variantes", detail.variantes().size()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    /** Création d'une variante (masquée, stock à 0) : administration seulement. */
    @Transactional
    @PostMapping("/{id}/variantes")
    public ResponseEntity<ProduitAdminResumeReponse> creerVariante(@PathVariable Long id, @RequestBody JsonNode corps) {
        ProduitAdminResumeReponse reponse = variantes.creer(id, corps);
        journal.enregistrer("VARIANTE_CREEE", "Produit", id, null, Map.of("champs", resume(corps)));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(reponse);
    }

    /** Modification partielle d'une variante : le prix et la publication exigent l'administration. */
    @Transactional
    @PatchMapping("/{id}/variantes/{varianteId}")
    public ResponseEntity<ProduitAdminResumeReponse> modifierVariante(Authentication authentification, @PathVariable Long id,
                                                                      @PathVariable Long varianteId,
                                                                      @RequestBody JsonNode corps) {
        ProduitAdminResumeReponse reponse = variantes.mettreAJour(id, varianteId, corps, estAdministration(authentification));
        journal.enregistrer("VARIANTE_MODIFIEE", "VarianteProduit", varianteId, null, Map.of("champs", resume(corps)));
        return sansCache(reponse);
    }

    private boolean reauthentificationValide(Authentication authentification) {
        return authentification != null && authentification.getPrincipal() instanceof org.springframework.security.oauth2.jwt.Jwt jwt
                && reauthentification.estValide(
                        sn.boutique.administration.securite.ReauthentificationInterceptor.famille(jwt));
    }

    static boolean estAdministration(Authentication authentification) {
        return authentification != null && authentification.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_SUPER_ADMIN"));
    }

    /** Noms et valeurs des champs reçus, sans le stock ni donnée personnelle : tel quel dans le journal. */
    private static String resume(JsonNode corps) {
        return corps.toString();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
