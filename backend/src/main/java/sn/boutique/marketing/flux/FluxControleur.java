package sn.boutique.marketing.flux;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /flux/…} (nginx les transmet au backend). Sans jeton : Merchant Center et Meta les lisent comme des pages
 * publiques, et robots.txt ne les bloque pas ; {@code X-Robots-Tag: noindex} les tient hors des résultats de
 * recherche. 404 tant que {@code FLUX_ACTIFS} n'est pas vrai.
 */
@RestController
@RequiredArgsConstructor
public class FluxControleur {

    private static final MediaType XML = new MediaType("application", "xml", StandardCharsets.UTF_8);
    private static final String ROBOTS = "X-Robots-Tag";

    private final FluxProduitsService service;

    @GetMapping("/flux/google-merchant.xml")
    public ResponseEntity<byte[]> google(@RequestHeader(value = HttpHeaders.ACCEPT_ENCODING, required = false) String encodages,
                                         @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String connu) {
        return servir(PlateformeFlux.GOOGLE, encodages, connu);
    }

    @GetMapping("/flux/meta-catalogue.xml")
    public ResponseEntity<byte[]> meta(@RequestHeader(value = HttpHeaders.ACCEPT_ENCODING, required = false) String encodages,
                                       @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String connu) {
        return servir(PlateformeFlux.META, encodages, connu);
    }

    private ResponseEntity<byte[]> servir(PlateformeFlux plateforme, String encodages, String connu) {
        if (!service.actifs()) {
            return ResponseEntity.notFound().header(ROBOTS, "noindex").cacheControl(CacheControl.noStore()).build();
        }
        FluxProduitsService.Flux flux = service.flux(plateforme);
        boolean gzip = accepteGzip(encodages);
        // Une représentation, un ETag : la version compressée a le sien
        String etag = "\"" + flux.empreinte() + (gzip ? "-gzip" : "") + "\"";
        boolean inchange = connu != null && Arrays.stream(connu.split(","))
                .map(String::strip)
                .map(e -> e.startsWith("W/") ? e.substring(2) : e)
                .anyMatch(e -> e.equals("*") || e.equals(etag));
        ResponseEntity.BodyBuilder reponse = ResponseEntity.status(inchange ? HttpStatus.NOT_MODIFIED : HttpStatus.OK)
                .header(ROBOTS, "noindex")
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING)
                .eTag(etag)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic());
        if (inchange) {
            return reponse.build();
        }
        if (gzip) {
            reponse.header(HttpHeaders.CONTENT_ENCODING, "gzip");
        }
        return reponse.contentType(XML).body(gzip ? flux.compresses() : flux.octets());
    }

    private static boolean accepteGzip(String encodages) {
        return encodages != null && Arrays.stream(encodages.toLowerCase(java.util.Locale.ROOT).split(","))
                .map(String::strip)
                .anyMatch(e -> (e.equals("gzip") || e.startsWith("gzip;")) && !e.replace(" ", "").matches("gzip;q=0(\\.0+)?"));
    }
}
