package sn.boutique.noyau.email;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Quota du fournisseur d'e-mails (préfixe {@code boutique.email.quota}) ; 0 : non surveillé.
 *
 * @param jour          e-mails autorisés par jour (EMAIL_QUOTA_JOUR ; offre gratuite de Resend : 100)
 * @param mois          e-mails autorisés par mois (EMAIL_QUOTA_MOIS ; offre gratuite de Resend : 3000)
 * @param seuilPourcent part du quota à partir de laquelle prévenir
 * @param partage       vide si le compte du fournisseur est à cette boutique seule ; sinon avec qui il est partagé
 *                      (EMAIL_QUOTA_PARTAGE, ex. « la boutique informatique ») : l'alerte le dit
 */
@Validated
@ConfigurationProperties(prefix = "boutique.email.quota")
public record ProprietesQuotaEmail(@Min(0) int jour, @Min(0) int mois, @Min(1) @Max(100) int seuilPourcent, String partage) {

    /** Nombre d'envois qui déclenche l'avertissement ; 0 si ce quota n'est pas surveillé. */
    public int seuil(int quota) {
        return (int) Math.ceil(quota * seuilPourcent / 100.0);
    }
}
