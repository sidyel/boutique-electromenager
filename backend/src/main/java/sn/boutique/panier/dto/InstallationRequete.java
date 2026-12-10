package sn.boutique.panier.dto;

import jakarta.validation.constraints.NotNull;

/** Le client coche ou décoche « Ajouter l'installation » sur une ligne du panier. */
public record InstallationRequete(@NotNull Boolean avec) {
}
