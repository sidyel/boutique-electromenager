import { jourLisible, libelleStatut, parcours, phraseLivraison } from './suivi-statuts';

describe('parcours', () => {
  it('paiement en ligne : attente de paiement, paiement reçu, préparation, livraison', () => {
    const etapes = parcours('PAYEE', 'MOBILE_MONEY', 'DOMICILE');

    expect(etapes.map((e) => e.statut)).toEqual(['EN_ATTENTE_PAIEMENT', 'PAYEE', 'EN_PREPARATION', 'EXPEDIEE', 'LIVREE']);
    expect(etapes.map((e) => e.etat)).toEqual(['faite', 'courante', 'a-venir', 'a-venir', 'a-venir']);
  });

  it('paiement à la livraison : appel de confirmation puis commande confirmée', () => {
    const etapes = parcours('EN_ATTENTE_CONFIRMATION', 'A_LA_LIVRAISON', 'DOMICILE');

    expect(etapes.map((e) => e.libelle).slice(0, 2)).toEqual(['Appel de confirmation', 'Commande confirmée']);
    expect(etapes[0].etat).toBe('courante');
  });

  it('retrait en boutique : « prête à retirer » et « retirée »', () => {
    const libelles = parcours('CONFIRMEE', 'A_LA_LIVRAISON', 'RETRAIT_MAGASIN').map((e) => e.libelle);

    expect(libelles).toContain('Prête à retirer');
    expect(libelles.at(-1)).toBe('Retirée');
  });

  it('une commande livrée a toutes ses étapes faites, aucune n est en cours', () => {
    const etats = parcours('LIVREE', 'MOBILE_MONEY', 'DOMICILE').map((e) => e.etat);

    expect(etats).toEqual(['faite', 'faite', 'faite', 'faite', 'faite']);
  });

  it('annulée ou remboursée : pas de parcours', () => {
    expect(parcours('ANNULEE', 'MOBILE_MONEY', 'DOMICILE')).toEqual([]);
    expect(parcours('REMBOURSEE', 'A_LA_LIVRAISON', 'DOMICILE')).toEqual([]);
  });

  it('commande sur devis : l’acompte puis la confirmation, jamais le paiement en ligne', () => {
    const etapes = parcours('EN_ATTENTE_CONFIRMATION', 'SUR_DEVIS', 'DOMICILE');

    expect(etapes.map((e) => e.statut).slice(0, 2)).toEqual(['EN_ATTENTE_CONFIRMATION', 'CONFIRMEE']);
    expect(etapes[0].libelle).toBe('Acompte');
  });

  it('commande sur devis en attente : « Acompte attendu », pas un appel de confirmation', () => {
    expect(libelleStatut('EN_ATTENTE_CONFIRMATION', 'SUR_DEVIS')).toBe('Acompte attendu');
    expect(libelleStatut('EN_ATTENTE_CONFIRMATION', 'A_LA_LIVRAISON')).toBe('À confirmer par téléphone');
  });
});

describe('date de livraison prévue', () => {
  it('écrit un jour du calendrier en français, sans décalage de fuseau', () => {
    expect(jourLisible('2026-12-15')).toBe('mardi 15 décembre');
  });

  it('signale une date estimée, pas une date fixée par l’équipe', () => {
    expect(phraseLivraison('2026-12-15', false)).toBe('mardi 15 décembre (date estimée)');
    expect(phraseLivraison('2026-12-15', true)).toBe('mardi 15 décembre');
  });
});
