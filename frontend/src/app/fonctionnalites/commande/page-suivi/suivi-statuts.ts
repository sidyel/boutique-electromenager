import { ModeLivraison, ModePaiement, StatutCommande } from '../../../noyau/api/modeles';

export const LIBELLES_STATUT: Record<StatutCommande, string> = {
  EN_ATTENTE_PAIEMENT: 'En attente de paiement',
  EN_ATTENTE_CONFIRMATION: 'À confirmer par téléphone',
  CONFIRMEE: 'Commande confirmée',
  PAYEE: 'Paiement reçu',
  EN_PREPARATION: 'En préparation',
  EXPEDIEE: 'Expédiée',
  LIVREE: 'Livrée',
  ANNULEE: 'Annulée',
  REMBOURSEE: 'Remboursée',
};

export interface EtapeSuivi {
  statut: StatutCommande;
  libelle: string;
  etat: 'faite' | 'courante' | 'a-venir';
}

/**
 * Parcours d'une commande, avec l'étape atteinte. Le parcours dépend du paiement (en ligne : paiement reçu ;
 * à la livraison : confirmation par téléphone) et du mode de livraison (« prête à retirer » en boutique).
 * Une commande annulée ou remboursée n'a pas de parcours : elle est annoncée à part.
 */
export function parcours(
  statut: StatutCommande,
  modePaiement: ModePaiement,
  modeLivraison: ModeLivraison,
): EtapeSuivi[] {
  if (statut === 'ANNULEE' || statut === 'REMBOURSEE') return [];
  const fractionne = modePaiement === 'ACOMPTE_SOLDE' || modePaiement === 'ECHELONNE';
  const debut: StatutCommande[] = fractionne
    ? ['EN_ATTENTE_PAIEMENT', 'CONFIRMEE']
    : modePaiement === 'A_LA_LIVRAISON' || modePaiement === 'SUR_DEVIS'
      ? ['EN_ATTENTE_CONFIRMATION', 'CONFIRMEE']
      : ['EN_ATTENTE_PAIEMENT', 'PAYEE'];
  const ordre: StatutCommande[] = [...debut, 'EN_PREPARATION', 'EXPEDIEE', 'LIVREE'];
  const courant = ordre.indexOf(statut);
  return ordre.map((etape, i) => ({
    statut: etape,
    libelle:
      modePaiement === 'SUR_DEVIS' && etape === 'EN_ATTENTE_CONFIRMATION' ? 'Acompte'
      : fractionne && etape === 'EN_ATTENTE_PAIEMENT' ? 'Premier versement'
      : fractionne && etape === 'CONFIRMEE' ? 'Commande confirmée'
      : libelleEtape(etape, modeLivraison),
    // Livrée est l'aboutissement : une fois atteinte, plus rien n'est « en cours »
    etat: i < courant || statut === 'LIVREE' ? 'faite' : i === courant ? 'courante' : 'a-venir',
  }));
}

function libelleEtape(statut: StatutCommande, modeLivraison: ModeLivraison): string {
  if (statut === 'EXPEDIEE') return modeLivraison === 'RETRAIT_MAGASIN' ? 'Prête à retirer' : 'En cours de livraison';
  if (statut === 'LIVREE') return modeLivraison === 'RETRAIT_MAGASIN' ? 'Retirée' : 'Livrée';
  if (statut === 'EN_ATTENTE_CONFIRMATION') return 'Appel de confirmation';
  return LIBELLES_STATUT[statut];
}

/** Une commande sur devis n'attend pas un appel : elle attend son acompte. */
export function libelleStatut(statut: StatutCommande, modePaiement: ModePaiement): string {
  return modePaiement === 'SUR_DEVIS' && statut === 'EN_ATTENTE_CONFIRMATION' ? 'Acompte attendu' : LIBELLES_STATUT[statut];
}

const FORMAT_JOUR = new Intl.DateTimeFormat('fr-FR', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' });

/** « mardi 15 décembre » pour un jour AAAA-MM-JJ (sans fuseau : c'est un jour du calendrier, pas un instant). */
export function jourLisible(jourIso: string): string {
  const [a, m, j] = jourIso.split('-').map(Number);
  return FORMAT_JOUR.format(new Date(Date.UTC(a, m - 1, j, 12)));
}

/** Phrase de livraison prévue ; « confirmée » quand l'équipe l'a fixée, sinon « estimée ». */
export function phraseLivraison(jourIso: string, fixee: boolean): string {
  return `${jourLisible(jourIso)}${fixee ? '' : ' (date estimée)'}`;
}
