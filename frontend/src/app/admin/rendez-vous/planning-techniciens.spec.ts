import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ApiAdminService } from '../noyau/api-admin.service';
import { InterventionPlanning, VuePlanning, ajouterJours } from './modeles-admin-rdv';
import { PlanningTechniciens, rangees } from './planning-techniciens';

const intervention = (numero: string, plus: Partial<InterventionPlanning> = {}): InterventionPlanning => ({
  rendezVousId: Number(numero.slice(-1)),
  numero,
  date: '2026-12-14',
  creneau: 'MATIN',
  dureeCreneaux: 1,
  zoneId: 1,
  zone: 'Dakar Plateau',
  client: 'Awa Diop',
  quartier: 'Médina',
  prestations: ['1 × Installation split'],
  technicienId: null,
  technicien: null,
  etape: null,
  confirmee: true,
  memeAdresse: [],
  aReaffecter: null,
  ...plus,
});

const VUE: VuePlanning = {
  du: '2026-12-14',
  jours: ['2026-12-14', '2026-12-15'],
  fermes: [],
  techniciens: [{ id: 3, nom: 'Moussa Fall', zoneIds: [1], absences: ['2026-12-15'] }],
  interventions: [
    intervention('CMD-1'),
    intervention('CMD-2', { technicienId: 3, technicien: 'Moussa Fall', creneau: 'APRES_MIDI', zoneId: 2, zone: 'Pikine' }),
  ],
  surcharges: [{ date: '2026-12-15', creneau: 'MATIN', interventions: 2, disponibles: 0 }],
  aReaffecter: [intervention('CMD-3', { technicienId: 3, technicien: 'Moussa Fall', aReaffecter: 'ABSENT', date: '2026-12-15' })],
};

describe('Planning des techniciens', () => {
  it('range par technicien (avec « Sans technicien ») ou par zone, et filtre par zone', () => {
    const parTechnicien = rangees(VUE, 'technicien', null);
    expect(parTechnicien.map((r) => r.nom)).toEqual(['Sans technicien', 'Moussa Fall']);
    expect(parTechnicien[1].cases[0].creneaux[1].interventions.map((i) => i.numero)).toEqual(['CMD-2']);
    expect(parTechnicien[1].cases[1].absent).toBe(true);

    expect(rangees(VUE, 'zone', null).map((r) => r.nom)).toEqual(['Dakar Plateau', 'Pikine']);
    expect(rangees(VUE, 'zone', 2).map((r) => r.nom)).toEqual(['Pikine']);
  });

  it('décale les dates sans effet de fuseau', () => {
    expect(ajouterJours('2026-12-31', 1)).toBe('2027-01-01');
    expect(ajouterJours('2026-12-14', -7)).toBe('2026-12-07');
  });

  it('affiche en tête les interventions à réaffecter et les créneaux sans assez de techniciens', async () => {
    const api = { get: () => Promise.resolve(VUE) };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(PlanningTechniciens);
    await fixture.whenStable();
    const texte = (fixture.nativeElement as HTMLElement).textContent ?? '';

    expect(texte).toContain('1 intervention(s) à réaffecter');
    expect(texte).toContain('Réaffecter CMD-3');
    expect(texte).toContain('2 intervention(s) pour 0 technicien(s) disponible(s)');
  });
});
