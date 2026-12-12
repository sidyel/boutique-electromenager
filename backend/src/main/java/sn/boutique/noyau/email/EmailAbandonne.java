package sn.boutique.noyau.email;

/**
 * Un e-mail important pour le client n'a pas pu partir (toutes les tentatives ont échoué, ou le quota du fournisseur est
 * atteint) : l'équipe doit appeler le client.
 *
 * @param quota vrai si le fournisseur a refusé l'envoi pour dépassement de quota
 */
public record EmailAbandonne(String modele, String sujet, String destinataire, boolean quota) {
}
