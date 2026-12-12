package sn.boutique.apresvente.service;

import sn.boutique.apresvente.modele.StatutSav;

/** Le statut d'une demande d'après-vente vient de changer (publié dans la transaction, traité après sa validation). */
public record StatutSavChange(long demandeId, StatutSav statut) {
}
