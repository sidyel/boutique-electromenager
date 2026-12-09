package sn.boutique.commande.dto;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.boutique.commande.modele.ZoneLivraison;

/** Zones de livraison dans le back-office. */
public final class ZoneLivraisonAdmin {

    private ZoneLivraisonAdmin() {
    }

    /**
     * @param commandes nombre de commandes passées dans la zone : au-delà de zéro, elle ne se supprime plus, elle se désactive
     * @param version   verrou optimiste
     */
    public record Ligne(long id, String nom, List<String> villesQuartiers, long tarif, int delaiJours, boolean actif,
                        long commandes, long version, boolean installationDisponible, int delaiInstallationJours,
                        int capaciteCreneau, long supplementDeplacement) {
        public static Ligne depuis(ZoneLivraison z, long commandes) {
            return new Ligne(z.getId(), z.getNom(), List.copyOf(z.getVillesQuartiers()), z.getTarif(), z.getDelaiJours(),
                    z.isActif(), commandes, z.getVersion(), z.isInstallationDisponible(), z.getDelaiInstallationJours(),
                    z.getCapaciteCreneau(), z.getSupplementDeplacement());
        }
    }

    /** {@code version} : obligatoire à la modification, ignorée à la création. */
    public record Requete(
            @NotBlank @Size(max = 80) String nom,
            @NotNull @Size(max = 100) List<@NotBlank @Size(max = 80) String> villesQuartiers,
            @Min(0) @Max(10_000_000) long tarif,
            @Min(0) @Max(60) int delaiJours,
            boolean actif,
            Long version,
            Boolean installationDisponible,
            @Min(0) @Max(60) Integer delaiInstallationJours,
            @Min(0) @Max(200) Integer capaciteCreneau,
            @Min(0) @Max(1_000_000) Long supplementDeplacement) {
    }
}
