package sn.boutique.apresvente.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.boutique.apresvente.modele.ObjetSav;
import sn.boutique.apresvente.modele.StatutSav;

/** Après-vente côté client (espace « Mon compte »). */
public final class SavClient {

    private SavClient() {
    }

    public record Appareil(long ligneId, String nom, String variante) {
    }

    /** Commande livrée sur laquelle une demande peut être ouverte. */
    public record CommandeEligible(String numero, Instant date, List<Appareil> appareils, boolean avecInstallation) {
    }

    public record DemandePhoto(@NotNull UUID cle) {
    }

    /** @param photos clés (une par fichier déjà envoyé au stockage, 10 au plus) */
    public record Creation(@NotBlank String commande, Long ligneId, @NotNull ObjetSav objet,
                           @NotBlank @Size(min = 10, max = 4000, message = "Décrivez le problème en quelques phrases (10 caractères au moins)") String description,
                           List<UUID> photos) {
    }

    public record Message(String auteur, boolean deLaBoutique, String contenu, Instant date) {
    }

    /** Intervention prévue : jour et moment, une fois la demande planifiée. */
    public record Passage(LocalDate date, String creneau) {
    }

    public record Ligne(long id, String commande, String appareil, ObjetSav objet, StatutSav statut, boolean payante,
                        Instant dateCreation, Instant dateModification) {
    }

    public record Detail(long id, String commande, String appareil, ObjetSav objet, StatutSav statut, String description,
                         String garantie, LocalDate garantieJusquAu, boolean payante, long montantEstime, String motifRefus,
                         Passage passage, List<Message> messages, List<String> photos, Instant dateCreation) {
    }
}
