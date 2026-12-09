package sn.boutique.catalogue.service;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sn.boutique.catalogue.depot.DefinitionCaracteristiqueDepot;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.ValeurCaracteristique;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Caractéristiques techniques saisies dans le back-office (formulaire et import CSV) : mêmes définitions, mêmes règles.
 * <p>
 * Une catégorie propose ses définitions <strong>et celles de ses parents</strong> (la plus proche l'emporte si deux
 * définitions ont la même clé). Chaque valeur est validée selon le type : texte (255 caractères), nombre (décimal, au
 * plus 4 décimales), oui/non, liste (parmi les options si elles sont définies, sinon texte libre).
 */
@Component
@RequiredArgsConstructor
public class CaracteristiquesAdmin {

    private static final int LONGUEUR_TEXTE = 255;
    private static final BigDecimal NOMBRE_MAX = new BigDecimal("999999999");
    private static final int DECIMALES_MAX = 4;

    private final DefinitionCaracteristiqueDepot definitionDepot;

    /** Valeur validée, prête à être copiée dans une {@link ValeurCaracteristique}. */
    public record Valeur(String texte, BigDecimal nombre, Boolean booleen) {
    }

    /** Valeur saisie (identifiant de définition, texte brut). */
    public record Saisie(Long definitionId, String valeur) {
    }

    /** Définitions applicables à la catégorie : la sienne puis celles de ses ancêtres, sans doublon de clé. */
    public List<DefinitionCaracteristique> applicables(Categorie categorie) {
        Map<Long, Integer> profondeur = new LinkedHashMap<>();
        int niveau = 0;
        for (Categorie c = categorie; c != null; c = c.getParent()) {
            profondeur.put(c.getId(), niveau++);
        }
        List<DefinitionCaracteristique> toutes = new ArrayList<>(definitionDepot.findByCategorieIdIn(profondeur.keySet()));
        toutes.sort(Comparator.comparingInt((DefinitionCaracteristique d) -> profondeur.get(d.getCategorie().getId()))
                .thenComparing(DefinitionCaracteristique::getGroupe).thenComparingInt(DefinitionCaracteristique::getOrdre));
        Map<String, DefinitionCaracteristique> parCle = new LinkedHashMap<>();
        for (DefinitionCaracteristique d : toutes) {
            parCle.putIfAbsent(d.getCle(), d);
        }
        return new ArrayList<>(parCle.values());
    }

    /** Valide un texte brut selon le type de la définition ; lève une erreur 422 en français sinon. */
    public Valeur valider(DefinitionCaracteristique definition, String brut) {
        String texte = brut == null ? "" : brut.strip();
        String etiquette = "« " + definition.getLibelle() + " »";
        if (texte.isEmpty()) {
            throw invalide(etiquette + " : la valeur est vide.");
        }
        return switch (definition.getType()) {
            case TEXTE -> new Valeur(texteCourt(etiquette, texte), null, null);
            case NOMBRE -> new Valeur(null, nombre(etiquette, texte), null);
            case BOOLEEN -> new Valeur(null, null, booleen(etiquette, texte));
            case LISTE -> new Valeur(liste(definition, etiquette, texte), null, null);
        };
    }

    /**
     * Remplace les valeurs de niveau produit par {@code saisies} (les valeurs propres à une variante ne bougent pas).
     * Une valeur vide est retirée ; une définition qui ne s'applique pas à la catégorie est refusée avec la liste des
     * libellés concernés.
     */
    public void remplacer(Produit produit, List<Saisie> saisies, List<DefinitionCaracteristique> applicables) {
        remplacer(produit, null, saisies, applicables);
    }

    /**
     * Même remplacement pour les valeurs propres à une variante ({@code variante} non nulle, déjà en base) : une valeur
     * vide est retirée, la variante reprend alors celle du produit.
     */
    public void remplacer(Produit produit, VarianteProduit variante, List<Saisie> saisies,
                          List<DefinitionCaracteristique> applicables) {
        Map<Long, DefinitionCaracteristique> parId = new HashMap<>();
        applicables.forEach(d -> parId.put(d.getId(), d));
        Map<Long, Valeur> valides = new LinkedHashMap<>();
        List<String> inapplicables = new ArrayList<>();
        Set<Long> vues = new HashSet<>();
        for (Saisie saisie : saisies == null ? List.<Saisie>of() : saisies) {
            DefinitionCaracteristique definition = parId.get(saisie.definitionId());
            if (definition == null) {
                inapplicables.add("définition n° " + saisie.definitionId());
                continue;
            }
            if (!vues.add(saisie.definitionId())) {
                throw invalide("« " + definition.getLibelle() + " » est saisie deux fois.");
            }
            if (saisie.valeur() == null || saisie.valeur().isBlank()) {
                continue;
            }
            valides.put(saisie.definitionId(), valider(definition, saisie.valeur()));
        }
        if (!inapplicables.isEmpty()) {
            throw new RegleMetierException("CARACTERISTIQUE_INAPPLICABLE",
                    "Ces caractéristiques ne s'appliquent pas à la catégorie du produit : " + String.join(", ", inapplicables)
                            + ". Retirez-les ou gardez l'ancienne catégorie.");
        }
        Map<Long, ValeurCaracteristique> existantes = new HashMap<>();
        produit.getCaracteristiques().stream().filter(v -> estPortee(v, variante))
                .forEach(v -> existantes.put(v.getDefinition().getId(), v));
        produit.getCaracteristiques()
                .removeIf(v -> estPortee(v, variante) && !valides.containsKey(v.getDefinition().getId()));
        valides.forEach((id, valeur) -> {
            ValeurCaracteristique cible = existantes.get(id);
            if (cible == null) {
                cible = ajouter(produit, variante, parId.get(id));
            }
            copier(cible, valeur);
        });
    }

    /** La valeur appartient-elle à cette variante (ou au produit, si {@code variante} est nulle) ? */
    public static boolean estPortee(ValeurCaracteristique valeur, VarianteProduit variante) {
        if (variante == null) {
            return valeur.getVariante() == null;
        }
        return valeur.getVariante() != null && variante.getId() != null
                && variante.getId().equals(valeur.getVariante().getId());
    }

    private static ValeurCaracteristique ajouter(Produit produit, VarianteProduit variante,
                                                 DefinitionCaracteristique definition) {
        ValeurCaracteristique valeur = produit.ajouterCaracteristique(definition);
        valeur.setVariante(variante);
        return valeur;
    }

    private static void copier(ValeurCaracteristique cible, Valeur valeur) {
        cible.setValeurTexte(valeur.texte());
        cible.setValeurNombre(valeur.nombre());
        cible.setValeurBooleen(valeur.booleen());
    }

    /** Refuse de laisser des valeurs (du produit ou d'une variante) qui ne s'appliquent plus à la catégorie. */
    public List<String> libellesInapplicables(Produit produit, List<DefinitionCaracteristique> applicables) {
        Set<Long> permises = new HashSet<>();
        applicables.forEach(d -> permises.add(d.getId()));
        return produit.getCaracteristiques().stream().map(ValeurCaracteristique::getDefinition)
                .filter(d -> !permises.contains(d.getId())).map(DefinitionCaracteristique::getLibelle).distinct().toList();
    }

    /** Valeur changée par une fusion : libellé de la caractéristique, ancienne et nouvelle valeur (texte brut). */
    public record ChangementValeur(String libelle, String avant, String apres) {
    }

    /** Valeur à écrire, déjà validée, avec ce qu'elle change. */
    public record Ecriture(DefinitionCaracteristique definition, Valeur valeur, ChangementValeur changement) {
    }

    /**
     * Fusionne des valeurs identifiées par la clé de leur définition (import CSV) : seules les valeurs données changent,
     * les autres restent. Une clé inconnue pour la catégorie est une erreur. Rend les valeurs réellement modifiées.
     */
    public List<ChangementValeur> fusionner(Produit produit, Map<String, String> parCle,
                                            List<DefinitionCaracteristique> applicables) {
        List<Ecriture> ecritures = preparer(produit, null, parCle, applicables);
        ecrire(produit, null, ecritures);
        return ecritures.stream().map(Ecriture::changement).toList();
    }

    /**
     * Valide les valeurs sans rien écrire et rend celles qui changent. {@code variante} : valeurs propres à cette variante
     * ({@code null} : celles du produit) ; une variante pas encore en base n'a aucune valeur existante.
     */
    public List<Ecriture> preparer(Produit produit, VarianteProduit variante, Map<String, String> parCle,
                                   List<DefinitionCaracteristique> applicables) {
        Map<String, DefinitionCaracteristique> definitions = new HashMap<>();
        applicables.forEach(d -> definitions.put(d.getCle(), d));
        List<String> inconnues = parCle.keySet().stream().filter(cle -> !definitions.containsKey(cle)).toList();
        if (!inconnues.isEmpty()) {
            throw new RegleMetierException("CARACTERISTIQUE_INCONNUE",
                    "Caractéristique inconnue pour la catégorie du produit : " + String.join(", ", inconnues) + ".");
        }
        Map<Long, ValeurCaracteristique> existantes = new HashMap<>();
        produit.getCaracteristiques().stream().filter(v -> estPortee(v, variante))
                .forEach(v -> existantes.put(v.getDefinition().getId(), v));
        List<Ecriture> ecritures = new ArrayList<>();
        parCle.forEach((cle, brut) -> {
            DefinitionCaracteristique definition = definitions.get(cle);
            Valeur valeur = valider(definition, brut);
            String apres = valeur.texte() != null ? valeur.texte()
                    : valeur.nombre() != null ? MiseEnFormeCatalogue.nombreBrut(valeur.nombre()) : valeur.booleen().toString();
            ValeurCaracteristique cible = existantes.get(definition.getId());
            String avant = cible == null ? null : MiseEnFormeCatalogue.valeurBrute(cible);
            if (!apres.equals(avant)) {
                ecritures.add(new Ecriture(definition, valeur, new ChangementValeur(definition.getLibelle(), avant, apres)));
            }
        });
        return ecritures;
    }

    public void ecrire(Produit produit, VarianteProduit variante, List<Ecriture> ecritures) {
        for (Ecriture e : ecritures) {
            ValeurCaracteristique cible = produit.getCaracteristiques().stream()
                    .filter(v -> estPortee(v, variante) && v.getDefinition().getId().equals(e.definition().getId()))
                    .findFirst().orElseGet(() -> ajouter(produit, variante, e.definition()));
            copier(cible, e.valeur());
        }
    }

    private static String texteCourt(String etiquette, String texte) {
        if (texte.length() > LONGUEUR_TEXTE) {
            throw invalide(etiquette + " : %d caractères au plus.".formatted(LONGUEUR_TEXTE));
        }
        return texte;
    }

    private static BigDecimal nombre(String etiquette, String texte) {
        String propre = texte.replace(" ", "").replace(" ", "").replace(" ", "").replace(',', '.');
        BigDecimal nombre;
        try {
            nombre = new BigDecimal(propre).stripTrailingZeros();
        } catch (NumberFormatException e) {
            throw invalide(etiquette + " : « " + texte + " » n'est pas un nombre.");
        }
        if (nombre.scale() > DECIMALES_MAX) {
            throw invalide(etiquette + " : %d décimales au plus.".formatted(DECIMALES_MAX));
        }
        if (nombre.abs().compareTo(NOMBRE_MAX) > 0) {
            throw invalide(etiquette + " : nombre trop grand.");
        }
        return nombre.scale() < 0 ? nombre.setScale(0) : nombre;
    }

    private static Boolean booleen(String etiquette, String texte) {
        return switch (sansAccents(texte)) {
            case "oui", "true", "vrai", "1" -> Boolean.TRUE;
            case "non", "false", "faux", "0" -> Boolean.FALSE;
            default -> throw invalide(etiquette + " : répondez « oui » ou « non ».");
        };
    }

    private static String liste(DefinitionCaracteristique definition, String etiquette, String texte) {
        List<String> options = definition.getOptions();
        if (options == null || options.isEmpty()) {
            return texteCourt(etiquette, texte);
        }
        String cherche = sansAccents(texte);
        return options.stream().filter(o -> sansAccents(o).equals(cherche)).findFirst()
                .orElseThrow(() -> invalide(etiquette + " : « " + texte + " » n'est pas dans la liste ("
                        + String.join(", ", options) + ")."));
    }

    private static String sansAccents(String texte) {
        return Normalizer.normalize(texte.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static RegleMetierException invalide(String message) {
        return new RegleMetierException("CARACTERISTIQUE_INVALIDE", message);
    }
}
