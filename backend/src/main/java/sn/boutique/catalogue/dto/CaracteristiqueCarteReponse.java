package sn.boutique.catalogue.dto;

/**
 * Caractéristique clé d'une carte produit : « Volume » → « 340 L ». Valeur de la variante retenue si elle en
 * a une propre, sinon celle du produit.
 */
public record CaracteristiqueCarteReponse(String libelle, String valeur) {
}
