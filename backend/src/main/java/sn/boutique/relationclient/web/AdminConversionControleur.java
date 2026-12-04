package sn.boutique.relationclient.web;

import java.time.LocalDate;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.marketing.service.conversion.ExportConversionsGoogleService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.relationclient.dto.RelationClient.PageConversions;
import sn.boutique.relationclient.service.ConversionAdminService;

/**
 * Journal des conversions publicitaires (lecture seule) et fichier d'import Google Ads, ADMIN et SUPER_ADMIN (règle
 * dans SecuriteConfig) ; l'export exige une réauthentification TOTP et est journalisé.
 */
@RestController
@RequestMapping("/api/admin/conversions")
@RequiredArgsConstructor
public class AdminConversionControleur {

    private static final int TAILLE_MAX = 100;

    private final ConversionAdminService conversions;
    private final ExportConversionsGoogleService exportGoogle;
    private final JournalAdministration journal;

    @ReauthentificationRequise
    @GetMapping("/export-google-ads.csv")
    public ResponseEntity<byte[]> exporterGoogleAds(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate du,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate au) {
        ExportConversionsGoogleService.Export export = exportGoogle.exporter(du, au);
        journal.enregistrer("EXPORT_CONVERSIONS_GOOGLE_ADS", "JournalConversion", "export", null,
                Map.of("du", du.toString(), "au", au.toString(), "lignes", export.lignes()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(export.nomFichier()).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(export.octets());
    }

    @GetMapping
    public ResponseEntity<PageConversions> lister(@RequestParam(required = false) String statut,
                                                  @RequestParam(required = false) String plateforme,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "25") int taille) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(conversions.lister(statut, plateforme, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }
}
