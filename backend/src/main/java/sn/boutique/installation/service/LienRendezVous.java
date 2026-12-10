package sn.boutique.installation.service;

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
 * Lien « choisir mon créneau » des e-mails de rendez-vous. Le jeton de suivi d'une commande n'est connu qu'à sa
 * création (seule son empreinte est en base) : ce lien-ci est calculé (HMAC de l'identifiant de la commande) et ne
 * donne accès qu'au rendez-vous, jamais à la commande ni à des données personnelles.
 */
@Component
public class LienRendezVous {

    private final SecretKey cle;
    private final ProprietesBoutique proprietes;

    public LienRendezVous(SecretKey cleSignatureJwt, ProprietesBoutique proprietes) {
        this.cle = cleSignatureJwt;
        this.proprietes = proprietes;
    }

    public String jeton(long commandeId) {
        return commandeId + "." + signature(commandeId);
    }

    public String url(long commandeId) {
        return proprietes.urlSiteSansBarre() + "/rendez-vous/" + jeton(commandeId);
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
        throw new RessourceIntrouvableException("Rendez-vous", "lien");
    }

    private String signature(long commandeId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(cle);
            // préfixe propre à cet usage : une signature d'un autre contexte ne vaut pas ici
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(("rendez-vous:" + commandeId).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
