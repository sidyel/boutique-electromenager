package sn.boutique.serveur;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Garde de démarrage : en production, ni la base, ni Redis, ni un compte de démonstration ne peuvent avoir pour mot de
 * passe une valeur d'exemple publiée dans le dépôt ({@code .env.exemple}, {@code application-dev.yml}).
 * <p>
 * « Production » : indexation autorisée, ou profil {@code prod} sur une adresse qui n'est pas celle de la machine (la
 * pile locale de développement tourne aussi en profil {@code prod}, sur {@code localhost}, avec ces valeurs). La
 * préproduction, publique, est donc couverte. Seules les empreintes SHA-256 sont dans le code ; le test
 * {@code VerificationMotsDePasseDeDeveloppementTest} vérifie qu'elles couvrent chaque mot de passe de ces deux fichiers.
 */
@Component
public class VerificationMotsDePasseDeDeveloppement {

    /** Empreintes SHA-256 des mots de passe d'exemple du dépôt. Les ajouter ici avec toute nouvelle valeur d'exemple. */
    static final Set<String> EMPREINTES_EXEMPLES = Set.of(
            "ca46247b797de40565d6d9a28696b07a7bb58eb8e7ce978eb2c93ec82c570db8");

    /** Propriété Spring → variable d'environnement à citer dans le message (jamais la valeur). */
    private static final Map<String, String> MOTS_DE_PASSE = new LinkedHashMap<>();

    static {
        MOTS_DE_PASSE.put("spring.datasource.password", "POSTGRES_PASSWORD");
        MOTS_DE_PASSE.put("spring.data.redis.password", "REDIS_MOT_DE_PASSE");
        MOTS_DE_PASSE.put("boutique.cache.redis.mot-de-passe", "REDIS_CACHE_MOT_DE_PASSE");
        MOTS_DE_PASSE.put("boutique.demo.admin-mot-de-passe", "DEMO_ADMIN_MOT_DE_PASSE");
        MOTS_DE_PASSE.put("boutique.demo.technicien-mot-de-passe", "DEMO_TECHNICIEN_MOT_DE_PASSE");
        MOTS_DE_PASSE.put("boutique.demo.client-mot-de-passe", "DEMO_CLIENT_MOT_DE_PASSE");
    }

    public VerificationMotsDePasseDeDeveloppement(Environment environnement, ProprietesBoutique boutique) {
        if (!enProduction(environnement, boutique)) {
            return;
        }
        List<String> refus = new ArrayList<>();
        MOTS_DE_PASSE.forEach((propriete, variable) -> {
            if (estValeurDExemple(environnement.getProperty(propriete))) {
                refus.add(variable);
            }
        });
        if (!refus.isEmpty()) {
            throw new IllegalStateException("Démarrage refusé : " + String.join(", ", refus) + " vaut une valeur d'exemple "
                    + "publiée dans le dépôt (.env.exemple, application-dev.yml). Générez-en une : openssl rand -hex 24.");
        }
    }

    static boolean enProduction(Environment environnement, ProprietesBoutique boutique) {
        if (boutique.indexationAutorisee()) {
            return true;
        }
        return environnement.acceptsProfiles(Profiles.of("prod"))
                && !VerificationEnvironnement.hoteLocal(URI.create(boutique.urlSite().strip()));
    }

    static boolean estValeurDExemple(String valeur) {
        return valeur != null && !valeur.isEmpty() && EMPREINTES_EXEMPLES.contains(empreinte(valeur));
    }

    static String empreinte(String valeur) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(valeur.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
