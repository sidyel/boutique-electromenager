package sn.boutique.panier.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record AjoutPackRequete(
        @NotNull(message = "Indiquez le pack") Long packId,
        @Min(value = 1, message = "La quantité est d'au moins 1")
        @Max(value = 99, message = "La quantité ne dépasse pas 99") int quantite) {
}
