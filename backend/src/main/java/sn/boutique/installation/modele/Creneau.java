package sn.boutique.installation.modele;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.Instant;

/** Demi-journées d'intervention, à l'heure de Dakar. Une intervention de deux créneaux commence le matin. */
public enum Creneau {

    MATIN(LocalTime.of(8, 0), "matin, de 8 h à 13 h"),
    APRES_MIDI(LocalTime.of(14, 0), "après-midi, de 14 h à 18 h");

    public static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    private final LocalTime debut;
    private final String libelle;

    Creneau(LocalTime debut, String libelle) {
        this.debut = debut;
        this.libelle = libelle;
    }

    public String libelle() {
        return libelle;
    }

    public Instant debutLe(LocalDate date) {
        return date.atTime(debut).atZone(DAKAR).toInstant();
    }
}
