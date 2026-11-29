package sn.boutique.noyau.erreur;

import java.util.List;

/**
 * Avertissement non bloquant : l'enregistrement est refusé (HTTP 409, code {@code AVERTISSEMENT}) tant que
 * l'appelant n'a pas confirmé (« Enregistrer quand même », paramètre {@code confirmer=true}). La liste des
 * avertissements est renvoyée dans la propriété {@code avertissements} du ProblemDetail.
 */
public class AvertissementRequisException extends ConflitException {

    private final List<String> avertissements;

    public AvertissementRequisException(List<String> avertissements) {
        super("AVERTISSEMENT", "Vérifiez ces points avant d'enregistrer : " + String.join(" ", avertissements));
        this.avertissements = List.copyOf(avertissements);
    }

    public List<String> getAvertissements() {
        return avertissements;
    }
}
