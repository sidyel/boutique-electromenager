package sn.boutique.catalogue.modele;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Encombrement d'un article à livrer (cahier électroménager §3.2). */
public enum ClasseLivraison {
    PETIT("Petit"),
    MOYEN("Moyen"),
    VOLUMINEUX("Volumineux"),
    TRES_VOLUMINEUX("Très volumineux");

    private final String libelle;

    ClasseLivraison(String libelle) {
        this.libelle = libelle;
    }

    public String getLibelle() {
        return libelle;
    }

    /** « TRES_VOLUMINEUX », « Très volumineux » ou « très volumineux » : la saisie d'un fichier est tolérante. */
    public static Optional<ClasseLivraison> depuis(String texte) {
        String cherche = Normalizer.normalize(texte.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replace(' ', '_').toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(c -> c.name().equals(cherche)).findFirst();
    }
}
