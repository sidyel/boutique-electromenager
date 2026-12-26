package sn.boutique.catalogue.service;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import tools.jackson.databind.JsonNode;

/**
 * Installation d'une variante (V63) : celle du produit (par défaut), une prestation précise, ou aucune. Ce choix change
 * ce que paie le client : il est réservé à l'administration, contrôlé (prestation active, de la bonne catégorie,
 * installation obligatoire respectée) et écrit au journal avec l'ancienne et la nouvelle valeur. Partagé par la fiche
 * produit du back-office et l'import CSV.
 */
@Service
@RequiredArgsConstructor
public class ReglageInstallationVariante {

    /** Valeur « celle du produit » (CSV, export, journal). */
    public static final String PRODUIT = "PRODUIT";
    /** Valeur « sans installation » (CSV, export, journal). */
    public static final String AUCUNE = "AUCUNE";

    private final PrestationDepot prestations;
    private final JournalAdministration journal;

    /** Réglage voulu : {@code sansInstallation} et {@code prestation} ne sont jamais renseignés ensemble. */
    public record Reglage(boolean sansInstallation, Prestation prestation) {

        public static final Reglage DU_PRODUIT = new Reglage(false, null);

        public String texte() {
            return sansInstallation ? AUCUNE : prestation == null ? PRODUIT : prestation.getCode();
        }

        boolean identique(VarianteProduit variante) {
            return sansInstallation == variante.isSansInstallation() && Objects.equals(prestation, variante.getPrestation());
        }
    }

    /** Colonne {@code variante_prestation} : « PRODUIT », « AUCUNE » ou le code d'une prestation (casse indifférente). */
    public Reglage depuisTexte(String texte) {
        String valeur = texte.strip();
        if (valeur.equalsIgnoreCase(PRODUIT)) {
            return Reglage.DU_PRODUIT;
        }
        if (valeur.equalsIgnoreCase(AUCUNE)) {
            return new Reglage(true, null);
        }
        return new Reglage(false, prestationParCode(valeur));
    }

    /** Prestation désignée par son code ; un code inconnu est une erreur claire. */
    public Prestation prestationParCode(String code) {
        return prestations.findByCode(code.strip().toUpperCase(Locale.ROOT)).orElseThrow(() -> new RegleMetierException(
                "PRESTATION_INCONNUE", "La prestation « " + code.strip() + " » n'existe pas : indiquez son code (écran "
                        + "Installation), « PRODUIT » pour reprendre celle du produit ou « AUCUNE » pour ne pas en proposer."));
    }

    /** Champ JSON {@code installation} : {@code {"mode": "PRODUIT" | "PRESTATION" | "AUCUNE", "prestationId": 12}}. */
    public Reglage depuisJson(JsonNode noeud) {
        if (noeud == null || !noeud.isObject() || !noeud.path("mode").isString()) {
            throw invalide();
        }
        return switch (noeud.path("mode").asString()) {
            case PRODUIT -> Reglage.DU_PRODUIT;
            case AUCUNE -> new Reglage(true, null);
            case "PRESTATION" -> {
                if (!noeud.path("prestationId").isIntegralNumber()) {
                    throw invalide();
                }
                long id = noeud.path("prestationId").asLong();
                yield new Reglage(false, prestations.findById(id)
                        .orElseThrow(() -> new RessourceIntrouvableException("Prestation", id)));
            }
            default -> throw invalide();
        };
    }

    /**
     * Vérifie le réglage sans rien écrire (l'import CSV contrôle toute la ligne avant d'écrire) : réservé à
     * l'administration s'il change quelque chose, prestation active et de la bonne catégorie, installation obligatoire
     * respectée.
     *
     * @param variante {@code null} pour une variante encore à créer (elle reprendrait alors celle du produit)
     * @return vrai si le réglage change quelque chose
     */
    public boolean verifier(Produit produit, VarianteProduit variante, Reglage reglage, boolean administration) {
        boolean change = variante == null ? !reglage.equals(Reglage.DU_PRODUIT) : !reglage.identique(variante);
        if (!change) {
            return false;
        }
        if (!administration) {
            throw new AccessDeniedException("Le choix de l'installation d'une variante change ce que paie le client : il "
                    + "est réservé à l'administration.");
        }
        Prestation prestation = reglage.prestation();
        if (prestation != null) {
            if (!prestation.isActif()) {
                throw new RegleMetierException("PRESTATION_INACTIVE",
                        "La prestation « %s » est désactivée : choisissez-en une autre.".formatted(prestation.getNom()));
            }
            verifierCategorie(prestation, produit.getCategorie());
        }
        Prestation effective = reglage.sansInstallation() ? null : prestation != null ? prestation : produit.getPrestation();
        if (produit.isInstallationObligatoire() && (effective == null || !effective.isActif())) {
            throw obligatoireSansPrestation(produit, variante == null ? "à créer" : variante.getLibelle());
        }
        return true;
    }

    /**
     * Vérifie puis applique le réglage s'il change quelque chose. Écrit au journal si {@code journaliser} (la variante
     * doit alors être en base) ; l'import CSV journalise lui-même une fois ses écritures faites.
     *
     * @return l'ancien réglage (texte) s'il a changé, sinon {@code null}
     */
    public String appliquer(VarianteProduit variante, Reglage reglage, boolean administration, boolean journaliser) {
        if (!verifier(variante.getProduit(), variante, reglage, administration)) {
            return null;
        }
        String avant = variante.reglageInstallation();
        variante.setSansInstallation(reglage.sansInstallation());
        variante.setPrestation(reglage.prestation());
        if (journaliser) {
            journaliser(variante, avant);
        }
        return avant;
    }

    public void journaliser(VarianteProduit variante, String avant) {
        journal.enregistrer("VARIANTE_INSTALLATION_MODIFIEE", "VarianteProduit", variante.getId(),
                Map.of("sku", variante.getSku(), "installation", avant),
                Map.of("sku", variante.getSku(), "installation", variante.reglageInstallation()));
    }

    /** Installation obligatoire : la variante doit avoir une installation active, sinon elle se vendrait sans. */
    public static void verifierObligatoire(Produit produit, VarianteProduit variante) {
        if (produit.isInstallationObligatoire() && variante.prestationActive() == null) {
            throw obligatoireSansPrestation(produit, variante.getLibelle());
        }
    }

    private static RegleMetierException obligatoireSansPrestation(Produit produit, String variante) {
        return new RegleMetierException("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION", ("L'installation est obligatoire "
                + "pour « %s », mais la variante « %s » n'aurait aucune installation active : choisissez-lui une "
                + "prestation active, ou retirez d'abord l'obligation sur le produit.").formatted(produit.getNom(), variante));
    }

    /** Une prestation limitée à des catégories ne s'applique qu'aux produits de l'une d'elles (ou d'une sous-catégorie). */
    public static void verifierCategorie(Prestation prestation, Categorie categorie) {
        if (!prestation.getCategorieIds().isEmpty() && !concerne(prestation, categorie)) {
            throw new RegleMetierException("PRESTATION_HORS_CATEGORIE",
                    "La prestation « %s » ne concerne pas la catégorie de ce produit.".formatted(prestation.getNom()));
        }
    }

    /** La catégorie, ou l'une de ses parentes, figure parmi celles de la prestation. */
    public static boolean concerne(Prestation prestation, Categorie categorie) {
        for (Categorie c = categorie; c != null; c = c.getParent()) {
            if (prestation.getCategorieIds().contains(c.getId())) {
                return true;
            }
        }
        return false;
    }

    private static RegleMetierException invalide() {
        return new RegleMetierException("INSTALLATION_INVALIDE", "Le champ « installation » attend {\"mode\": \"PRODUIT\"}, "
                + "{\"mode\": \"AUCUNE\"} ou {\"mode\": \"PRESTATION\", \"prestationId\": <identifiant>}.");
    }
}
