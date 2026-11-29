package sn.boutique.catalogue.service;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Import et export CSV du catalogue (préfixe {@code boutique.import-catalogue}).
 *
 * @param tailleMax      poids maximal du fichier importé (nginx est réglé un peu au-dessus : NGINX_TAILLE_MAX_IMPORT)
 * @param lignesMax      nombre maximal de lignes de données par import
 * @param lignesMaxExport nombre maximal de lignes (variantes) d'un export
 */
@Validated
@ConfigurationProperties(prefix = "boutique.import-catalogue")
public record ProprietesImportCatalogue(
        @NotNull DataSize tailleMax,
        @Positive int lignesMax,
        @Positive int lignesMaxExport) {
}
