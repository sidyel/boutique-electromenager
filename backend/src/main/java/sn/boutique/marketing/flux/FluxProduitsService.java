package sn.boutique.marketing.flux;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Les deux flux gardés en mémoire, déjà compressés, et régénérés toutes les heures (tâche planifiée, ou à la demande
 * si la copie a vieilli). Si une régénération échoue, la copie précédente reste servie.
 */
@Slf4j
@Service
public class FluxProduitsService {

    static final Duration DUREE = Duration.ofHours(1);

    /** @param empreinte base de l'ETag : change seulement quand le contenu change */
    public record Flux(byte[] octets, byte[] compresses, String empreinte) {
    }

    private record Copie(Instant date, Map<PlateformeFlux, Flux> flux) {
    }

    private final ProprietesFlux proprietes;
    private final ProprietesBoutique boutique;
    private final LectureArticlesFlux lecture;
    private final ParametresSiteDepot parametres;
    private final Clock horloge;
    private volatile Copie copie;

    FluxProduitsService(ProprietesFlux proprietes, ProprietesBoutique boutique, LectureArticlesFlux lecture,
                        ParametresSiteDepot parametres, Clock horloge) {
        this.proprietes = proprietes;
        this.boutique = boutique;
        this.lecture = lecture;
        this.parametres = parametres;
        this.horloge = horloge;
    }

    @PostConstruct
    void signaler() {
        if (proprietes.actifs() && !boutique.indexationAutorisee()) {
            log.warn("FLUX_ACTIFS=true alors que INDEXATION_AUTORISEE=false : robots.txt interdit les pages produits, "
                    + "les régies ne pourront pas les vérifier. À n'utiliser qu'en production.");
        }
    }

    public boolean actifs() {
        return proprietes.actifs();
    }

    public Flux flux(PlateformeFlux plateforme) {
        Copie actuelle = copie;
        if (actuelle == null || !actuelle.date().plus(DUREE).isAfter(horloge.instant())) {
            actuelle = rafraichir(actuelle);
        }
        return actuelle.flux().get(plateforme);
    }

    @Scheduled(fixedDelayString = "${boutique.flux.intervalle:PT1H}", initialDelayString = "${boutique.flux.delai-initial:PT30S}")
    public void regenererPeriodiquement() {
        if (proprietes.actifs()) {
            regenerer();
        }
    }

    /** Une seule régénération à la demande à la fois : les autres requêtes attendent son résultat. */
    private synchronized Copie rafraichir(Copie perimee) {
        if (copie != perimee) {
            return copie;
        }
        try {
            return regenerer();
        } catch (RuntimeException e) {
            if (perimee == null) {
                throw e;
            }
            log.error("Flux produits non régénérés, ancienne copie servie", e);
            return perimee;
        }
    }

    public synchronized void oublier() {
        copie = null;
    }

    private synchronized Copie regenerer() {
        List<ArticleFlux> articles = lecture.lire();
        String nomSite = parametres.lire().getNomSite();
        for (ArticleFlux article : articles) {
            if (article.id().length() > PlateformeFlux.GOOGLE.longueurMaxId()) {
                log.warn("SKU {} de plus de 50 caractères : absent du flux Google Merchant", article.id());
            }
        }
        Map<PlateformeFlux, Flux> flux = new EnumMap<>(PlateformeFlux.class);
        for (PlateformeFlux plateforme : PlateformeFlux.values()) {
            byte[] octets = EcritureFlux.ecrire(plateforme, nomSite, boutique.urlSiteSansBarre(), articles);
            flux.put(plateforme, new Flux(octets, compresser(octets), empreinte(octets)));
        }
        copie = new Copie(horloge.instant(), flux);
        log.info("Flux produits régénérés : {} variante(s)", articles.size());
        return copie;
    }

    private static byte[] compresser(byte[] octets) {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(sortie)) {
            gzip.write(octets);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sortie.toByteArray();
    }

    private static String empreinte(byte[] octets) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(octets), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
