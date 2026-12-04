package sn.boutique.marketing.flux;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Flux produits (préfixe {@code boutique.flux}).
 *
 * @param actifs {@code FLUX_ACTIFS} : faux par défaut, pour qu'une préproduction ne publie jamais de données de
 *               démonstration ; faux, les adresses des flux répondent 404
 */
@ConfigurationProperties("boutique.flux")
public record ProprietesFlux(boolean actifs) {
}
