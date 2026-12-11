package sn.boutique.devis;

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
 * Lien client d'un devis : {@code /mon-devis/{id}.{signature}}. Signé, donc non devinable sans rien stocker ; la durée de
 * vie suit la validité du devis, vérifiée à chaque lecture.
 */
@Component
public class LienDevis {

    private final SecretKey cle;
    private final ProprietesBoutique proprietes;

    public LienDevis(SecretKey cleSignatureJwt, ProprietesBoutique proprietes) {
        this.cle = cleSignatureJwt;
        this.proprietes = proprietes;
    }

    public String jeton(long devisId) {
        return devisId + "." + signature(devisId);
    }

    public String url(long devisId) {
        return proprietes.urlSiteSansBarre() + "/mon-devis/" + jeton(devisId);
    }

    public long devisDe(String jeton) {
        int point = jeton == null ? -1 : jeton.indexOf('.');
        if (point > 0 && point <= 18 && jeton.substring(0, point).chars().allMatch(Character::isDigit)) {
            long id = Long.parseLong(jeton.substring(0, point));
            if (MessageDigest.isEqual(signature(id).getBytes(StandardCharsets.US_ASCII),
                    jeton.substring(point + 1).getBytes(StandardCharsets.US_ASCII))) {
                return id;
            }
        }
        throw new RessourceIntrouvableException("Devis", "lien");
    }

    private String signature(long devisId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(cle);
            // Préfixe propre aux devis : la signature d'un rendez-vous ne vaut rien ici
            byte[] empreinte = mac.doFinal(("devis:" + devisId).getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(empreinte);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
