package sn.boutique.installation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.StatutRendezVous;

public final class RendezVousDto {

    private RendezVousDto() {
    }

    /** Créneau choisi (à la commande, depuis le suivi, le compte ou l'administration). */
    public record ChoixCreneau(@NotNull(message = "La date est obligatoire") LocalDate date,
                               @NotNull(message = "Le créneau est obligatoire") Creneau creneau) {
    }

    /**
     * Ce que voit le client.
     *
     * @param peutChoisir    choisir ou changer de créneau en ligne
     * @param peutAnnuler    annuler le rendez-vous prévu
     * @param blocage        sinon, pourquoi (le client doit appeler) ; {@code message} l'explique
     */
    public record VueClient(StatutRendezVous statut, LocalDate date, Creneau creneau, int dureeCreneaux, boolean peutChoisir,
                            boolean peutAnnuler, int reportsRestants, String blocage, String message) {
    }
}
