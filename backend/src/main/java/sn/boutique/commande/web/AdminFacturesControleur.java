package sn.boutique.commande.web;

import java.time.LocalDate;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.commande.facture.PiecesComptablesService;
import sn.boutique.commande.facture.PiecesComptablesService.ExportCsv;
import sn.boutique.commande.facture.PiecesComptablesService.Resultat;
import sn.boutique.commande.facture.PiecesComptablesService.Type;

/**
 * Liste des factures et avoirs et export CSV pour le comptable. Administration seulement (règle dans SecuriteConfig) ;
 * l'export exige une réauthentification TOTP et est journalisé.
 */
@RestController
@RequestMapping("/api/admin/factures")
@RequiredArgsConstructor
public class AdminFacturesControleur {

    private static final int TAILLE_MAX = 100;

    private final PiecesComptablesService pieces;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<Resultat> lister(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate du,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate au,
            @RequestParam(defaultValue = "TOUS") Type type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int taille) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(pieces.rechercher(q, du, au, type, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }

    @ReauthentificationRequise
    @GetMapping("/export.csv")
    public ResponseEntity<byte[]> exporterCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate du,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate au) {
        ExportCsv export = pieces.exporter(du, au);
        journal.enregistrer("EXPORT_PIECES_COMPTABLES", "Facture", "export", null,
                Map.of("du", du.toString(), "au", au.toString(), "lignes", export.lignes()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(export.nomFichier()).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(export.octets());
    }
}
