package sn.boutique.echeancier;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Lien « mes versements » des e-mails de rappel et de reçu. Le jeton de suivi d'une commande n'existe en clair qu'à sa
 * création : ce lien est calculé (HMAC de l'identifiant de la commande, avec un préfixe propre à cet usage) et ne donne
 * accès qu'à l'échéancier, au paiement d'un versement et aux reçus, jamais à la commande entière.
 */
@Component
public class LienEcheancier {

    private final SecretKey cle;
    private final ProprietesBoutique proprietes;

    public LienEcheancier(SecretKey cleSignatureJwt, ProprietesBoutique proprietes) {
        this.cle = cleSignatureJwt;
        this.proprietes = proprietes;
    }

    public String jeton(long commandeId) {
        return commandeId + "." + signature(commandeId);
    }

    public String url(long commandeId) {
        return proprietes.urlSiteSansBarre() + "/mes-versements/" + jeton(commandeId);
    }

    /** @return la commande désignée ; 404 pour tout jeton mal formé ou falsifié */
    public long commandeDe(String jeton) {
        int point = jeton == null ? -1 : jeton.indexOf('.');
        if (point > 0 && point <= 18 && jeton.substring(0, point).chars().allMatch(Character::isDigit)) {
            long commandeId = Long.parseLong(jeton.substring(0, point));
            if (MessageDigest.isEqual(signature(commandeId).getBytes(StandardCharsets.US_ASCII),
                    jeton.substring(point + 1).getBytes(StandardCharsets.US_ASCII))) {
                return commandeId;
            }
        }
        throw new RessourceIntrouvableException("Versements", "lien");
    }

    private String signature(long commandeId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(cle);
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(("echeancier:" + commandeId).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
