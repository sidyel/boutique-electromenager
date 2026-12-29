package sn.boutique.noyau.erreur;

import java.util.Map;

/**
 * Action impossible dans l'état actuel de la ressource (retirer la dernière image d'un produit publié…). HTTP 409.
 * Les {@code proprietes} facultatives sont ajoutées telles quelles au ProblemDetail (ex. motifs d'un refus).
 */
public class ConflitException extends RuntimeException {

    private final String code;
    private final Map<String, Object> proprietes;

    public ConflitException(String code, String message) {
        this(code, message, Map.of());
    }

    public ConflitException(String code, String message, Map<String, Object> proprietes) {
        super(message);
        this.code = code;
        this.proprietes = Map.copyOf(proprietes);
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> getProprietes() {
        return proprietes;
    }
}
