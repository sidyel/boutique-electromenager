import { LigneRdv } from './modeles-admin-rdv';
import { grouper } from './planning-rdv';

const ligne: LigneRdv = {
  numero: 'CMD-1', statut: 'PREVU', date: '2026-12-14', creneau: 'MATIN', dureeCreneaux: 2, zoneId: 1, zone: 'Plateau',
  client: 'Awa', telephone: null, adresse: null, statutCommande: 'CONFIRMEE', livraisonMemeJour: false, aAppeler: null, technicienId: null, technicien: null, etape: null,
};

describe('grouper (planning des rendez-vous)', () => {
  it('range par jour, créneau et zone, une journée entière comptant aussi l’après-midi', () => {
    const occupation = { date: '2026-12-14', zoneId: 1, zone: 'Plateau', prises: 1, capacite: 10 };
    const jours = grouper({
      occupations: [{ ...occupation, creneau: 'MATIN' }, { ...occupation, creneau: 'APRES_MIDI' }],
      rendezVous: [ligne],
    });

    expect(jours).toHaveLength(1);
    expect(jours[0].creneaux.map((c) => c.zones[0].lignes.length)).toEqual([1, 0]);
    expect(jours[0].creneaux[1].zones[0].occupation?.prises).toBe(1);
  });

  it('masque les créneaux sans rien à montrer', () => {
    const jours = grouper({
      occupations: [{ date: '2026-12-15', zoneId: 1, zone: 'Plateau', creneau: 'MATIN', prises: 0, capacite: 4 }],
      rendezVous: [],
    });
    expect(jours).toEqual([]);
  });
});
