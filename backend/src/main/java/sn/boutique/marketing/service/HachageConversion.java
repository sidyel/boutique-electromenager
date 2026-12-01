package sn.boutique.marketing.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import sn.boutique.noyau.telephone.TelephoneSenegal;

/**
 * Normalisation puis hachage SHA-256 des données d'un client pour les régies publicitaires (conversions
 * améliorées de Google Ads, API Conversions de Meta). Les régies comparent des empreintes : une normalisation
 * différente de la leur donne une empreinte différente, donc aucune correspondance.
 * <p>
 * Règles de Google (conversions améliorées) : e-mail en minuscules sans espaces, points supprimés avant
 * l'arobase pour gmail.com et googlemail.com ; téléphone au format E.164 avec « + » ; prénom et nom en minuscules,
 * sans ponctuation. Empreinte = SHA-256 en hexadécimal minuscule. Une valeur vide ou invalide donne {@code null}
 * (jamais l'empreinte d'une chaîne vide).
 * <p>
 * Jamais de donnée en clair dans les réponses ni dans les journaux : seules les empreintes sortent d'ici.
 */
public final class HachageConversion {

    private static final Pattern PONCTUATION = Pattern.compile("[^\\p{L}\\p{N} ]");
    private static final Pattern ESPACES = Pattern.compile("\s+");

    private HachageConversion() {
    }

    /** SHA-256 hexadécimal minuscule d'une valeur DÉJÀ normalisée ; {@code null} si elle est vide. */
    public static String sha256(String valeurNormalisee) {
        if (valeurNormalisee == null || valeurNormalisee.isEmpty()) {
            return null;
        }
        try {
            byte[] empreinte = MessageDigest.getInstance("SHA-256").digest(valeurNormalisee.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(empreinte);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    /** E-mail normalisé selon Google : minuscules, sans espaces, sans points avant l'arobase pour Gmail. */
    public static Optional<String> emailGoogle(String email) {
        if (email == null) {
            return Optional.empty();
        }
        String propre = email.strip().toLowerCase(Locale.ROOT);
        int arobase = propre.indexOf('@');
        if (arobase <= 0 || arobase == propre.length() - 1 || propre.indexOf('@', arobase + 1) >= 0) {
            return Optional.empty();
        }
        String local = propre.substring(0, arobase);
        String domaine = propre.substring(arobase + 1);
        if (domaine.equals("gmail.com") || domaine.equals("googlemail.com")) {
            local = local.replace(".", "");
        }
        return local.isEmpty() ? Optional.empty() : Optional.of(local + "@" + domaine);
    }

    /** Téléphone E.164 (« +221771234567 ») ; vide si ce n'est pas un numéro sénégalais valide. */
    public static Optional<String> telephoneE164(String telephone) {
        return TelephoneSenegal.normaliser(telephone);
    }

    /** Prénom ou nom : minuscules, sans ponctuation, espaces simples. */
    public static Optional<String> nomPropre(String valeur) {
        if (valeur == null) {
            return Optional.empty();
        }
        String propre = ESPACES.matcher(PONCTUATION.matcher(valeur.strip().toLowerCase(Locale.ROOT)).replaceAll(""))
                .replaceAll(" ").strip();
        return propre.isEmpty() ? Optional.empty() : Optional.of(propre);
    }
}
