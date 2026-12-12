package sn.boutique.noyau.consentement;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Consentement du visiteur aux traceurs (mesure d'audience, publicité), lu dans le cookie premier-partie
 * {@value #NOM_COOKIE} que pose le bandeau du site. Le serveur ne croit jamais une valeur envoyée dans le
 * corps d'une requête : seul ce cookie fait foi.
 * <p>
 * Format : {@code v1.a<0|1>.p<0|1>.<secondes>} (audience, publicité, date du choix en secondes Unix).
 * Le choix vaut {@link #VALIDITE} (6 mois) ; au-delà, ou si le cookie est absent, illisible ou d'une autre
 * version, <strong>le consentement est refusé</strong>. Hors requête (tâche planifiée), il est refusé aussi :
 * le consentement donné à la commande est conservé sur la commande (colonne
 * {@code consentement_publicitaire}).
 */
@Service
public class ConsentementService {

    public static final String NOM_COOKIE = "em_consentement";
    /** Six mois, comme la durée du cookie posé par le navigateur. */
    public static final Duration VALIDITE = Duration.ofDays(183);

    private static final Pattern FORMAT = Pattern.compile("^v1\\.a([01])\\.p([01])\\.(\\d{1,12})$");

    public enum Finalite {
        /** Statistiques de visite (Google Analytics). */
        MESURE_AUDIENCE,
        /** Identifiants de clic et cookies Meta, conversions côté serveur. */
        MESURE_PUBLICITAIRE
    }

    /** Choix du visiteur. */
    public record Choix(boolean audience, boolean publicite) {
        static final Choix REFUSE = new Choix(false, false);
    }

    private final Clock horloge;

    public ConsentementService(Clock horloge) {
        this.horloge = horloge;
    }

    /** @return vrai si le visiteur de la requête en cours a consenti à cette finalité */
    public boolean autorise(Finalite finalite) {
        Choix choix = choixDeLaRequeteEnCours();
        return finalite == Finalite.MESURE_PUBLICITAIRE ? choix.publicite() : choix.audience();
    }

    /** Le visiteur a répondu au bandeau et refuse cette finalité (à distinguer de l'absence de réponse). */
    public boolean refusExprime(Finalite finalite) {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributs
                && cookieValable(attributs.getRequest())
                && !autorise(finalite);
    }

    private boolean cookieValable(HttpServletRequest requete) {
        Cookie[] cookies = requete.getCookies();
        // lire() rend l'instance REFUSE elle-même quand il n'y a aucun choix valable
        return cookies != null && lire(requete) != Choix.REFUSE;
    }

    /** Choix lu dans les cookies de la requête en cours ; tout refusé hors requête. */
    public Choix choixDeLaRequeteEnCours() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributs) {
            return lire(attributs.getRequest());
        }
        return Choix.REFUSE;
    }

    /** Choix valable lu dans la requête, sinon tout refusé. */
    public Choix lire(HttpServletRequest requete) {
        Cookie[] cookies = requete.getCookies();
        if (cookies == null) {
            return Choix.REFUSE;
        }
        for (Cookie cookie : cookies) {
            if (NOM_COOKIE.equals(cookie.getName())) {
                return analyser(cookie.getValue());
            }
        }
        return Choix.REFUSE;
    }

    Choix analyser(String valeur) {
        if (valeur == null) {
            return Choix.REFUSE;
        }
        Matcher m = FORMAT.matcher(valeur);
        if (!m.matches()) {
            return Choix.REFUSE;
        }
        Instant date = Instant.ofEpochSecond(Long.parseLong(m.group(3)));
        Instant maintenant = horloge.instant();
        // Une date dans le futur (au-delà d'un jour de décalage d'horloge) ou trop ancienne : choix refusé
        if (date.isAfter(maintenant.plus(Duration.ofDays(1))) || date.plus(VALIDITE).isBefore(maintenant)) {
            return Choix.REFUSE;
        }
        return new Choix("1".equals(m.group(1)), "1".equals(m.group(2)));
    }
}
