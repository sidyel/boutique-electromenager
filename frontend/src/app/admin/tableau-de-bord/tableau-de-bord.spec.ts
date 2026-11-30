import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SessionService } from '../../noyau/auth/session.service';
import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { ActionsAFaire, Chiffres, bornesPeriode, formaterTaux } from './modeles-tableau-de-bord';
import { TableauDeBord } from './tableau-de-bord';

registerLocaleData(localeFr);

const ACTIONS: ActionsAFaire = {
  genereLe: '2026-11-30T10:00:00Z',
  actions: [
    { code: 'COMMANDES_A_CONFIRMER', libelle: 'Commandes à confirmer', nombre: 3, montant: null, ancienneteJours: 2, dont: null, libelleDont: null, lien: '/admin/commandes/a-confirmer' },
    { code: 'REMBOURSEMENTS_EN_LIGNE', libelle: 'Remboursements en ligne à faire', nombre: 1, montant: 4000, ancienneteJours: 0, dont: null, libelleDont: null, lien: '/admin/paiements' },
    { code: 'SAV_OUVERTES', libelle: 'Demandes après-vente ouvertes', nombre: 5, montant: null, ancienneteJours: 9, dont: 2, libelleDont: 'sans première réponse', lien: '/admin/sav' },
    { code: 'STOCK_RUPTURES', libelle: 'Variantes en rupture de stock', nombre: 0, montant: null, ancienneteJours: null, dont: null, libelleDont: null, lien: '/admin/stock?filtre=rupture' },
  ],
};

const CHIFFRES: Chiffres = {
  du: '2026-11-01', au: '2026-11-30',
  commandes: { passees: 12, annulees: 3, retenues: 9, valeurRetenues: 810000, panierMoyen: 90000 },
  encaissements: { livraison: 300000, enLigne: 500000, avoirs: 50000, net: 750000 },
  meilleuresVentes: [
    { sku: 'SKU-A', nom: 'PC portable A', quantite: 4, chiffreAffaires: 400000 },
    { sku: 'SKU-B', nom: 'Souris B', quantite: 10, chiffreAffaires: 50000 },
  ],
  sources: [
    { source: 'facebook', commandes: 5, chiffreAffaires: 450000, directOuInconnu: false },
    { source: 'direct ou inconnu', commandes: 4, chiffreAffaires: 360000, directOuInconnu: true },
  ],
  annulationsLivraison: { commandes: 7, annulees: 3, tauxBp: 4286, parMotif: [{ motif: 'FAUX_NUMERO', libelle: 'Faux numéro', nombre: 2 }, { motif: 'NON_RENSEIGNE', libelle: 'Motif non renseigné', nombre: 1 }] },
  paniers: { actifs: 40, commandes: 12, tauxBp: 3000 },
  serie: { pas: 'JOUR', points: [
    { debut: '2026-11-01', commandes: 2, encaisseNet: 100000 },
    { debut: '2026-11-02', commandes: 0, encaisseNet: -20000 },
    { debut: '2026-11-03', commandes: 5, encaisseNet: 300000 },
  ] },
};

type Appels = { url: string; params: Record<string, string> }[];

async function charger(role: string, appels: Appels, chiffres: Chiffres | null = CHIFFRES): Promise<ComponentFixture<TableauDeBord>> {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  (TestBed.inject(SessionService) as unknown as { utilisateur: { set: (v: unknown) => void } }).utilisateur.set({ id: 1, role });
  const http = TestBed.inject(HttpTestingController);
  const fixture = TestBed.createComponent(TableauDeBord);
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const vus: TestRequest[] = http.match(() => true);
      for (const r of vus) {
        appels.push({ url: r.request.url, params: Object.fromEntries(r.request.params.keys().map((k) => [k, r.request.params.get(k)!])) });
        r.flush(r.request.url.endsWith('/actions') ? ACTIONS : chiffres, { status: 200, statusText: 'OK' });
      }
      return vus.length;
    },
  });
  return fixture;
}

describe('TableauDeBord', () => {
  it('affiche chaque compteur avec son lien, son montant, son ancienneté et le détail « dont »', async () => {
    const appels: Appels = [];
    const fixture = await charger('SERVICE_CLIENT', appels);
    const el: HTMLElement = fixture.nativeElement;

    const cartes = [...el.querySelectorAll<HTMLAnchorElement>('a.compteur')];
    expect(cartes.length).toBe(4);
    const parCode = (code: string) => el.querySelector<HTMLAnchorElement>(`a.compteur[data-code="${code}"]`)!;
    expect(parCode('COMMANDES_A_CONFIRMER').getAttribute('href')).toBe('/admin/commandes/a-confirmer');
    expect(parCode('COMMANDES_A_CONFIRMER').querySelector('.compteur__nombre')!.textContent).toBe('3');
    expect(parCode('COMMANDES_A_CONFIRMER').textContent).toContain('depuis 2 jours');
    expect(parCode('REMBOURSEMENTS_EN_LIGNE').textContent).toContain('4');
    expect(parCode('REMBOURSEMENTS_EN_LIGNE').textContent).toContain('FCFA');
    expect(parCode('REMBOURSEMENTS_EN_LIGNE').textContent).toContain("aujourd'hui");
    expect(parCode('SAV_OUVERTES').textContent).toContain('2 sans première réponse');
    // Le filtre de stock voyage dans l'adresse
    expect(parCode('STOCK_RUPTURES').getAttribute('href')).toBe('/admin/stock?filtre=rupture');
    expect(parCode('STOCK_RUPTURES').textContent).toContain('Rien à traiter');
    expect(parCode('STOCK_RUPTURES').classList).toContain('compteur--zero');
    expect(parCode('SAV_OUVERTES').classList).toContain('compteur--a-traiter');
  });

  it("n'appelle jamais les chiffres ni n'affiche leur section pour un rôle hors administration", async () => {
    const appels: Appels = [];
    const fixture = await charger('GESTIONNAIRE_STOCK', appels);
    expect(appels.map((a) => a.url).filter((u) => u.includes('tableau-de-bord'))).toEqual(['/api/admin/tableau-de-bord/actions']);
    expect((fixture.nativeElement as HTMLElement).textContent).not.toContain('Chiffres de la période');
  });

  it("charge par défaut les 30 derniers jours et nomme clairement chaque chiffre, avec ses définitions", async () => {
    const appels: Appels = [];
    const fixture = await charger('ADMIN', appels);
    const el: HTMLElement = fixture.nativeElement;
    const demande = appels.find((a) => a.url.endsWith('/chiffres'))!;
    const bornes = bornesPeriode('30', new Date());
    expect(demande.params).toEqual({ du: bornes.du, au: bornes.au });

    expect(el.querySelector('[data-chiffre="passees"]')!.textContent).toBe('12');
    expect(el.textContent).toContain('Commandes passées');
    expect(el.textContent).toContain("CA encaissé, net d'avoirs");
    expect(el.querySelector('[data-chiffre="encaisse-net"]')!.textContent).toContain('750');
    expect(el.textContent).toContain("Ce n'est pas la valeur des commandes passées");
    expect(el.querySelector('[data-chiffre="panier-moyen"]')!.textContent).toContain('90');
    // Annulations à la livraison : taux et motifs
    expect(el.querySelector('[data-chiffre="annulations"]')!.textContent).toContain('42,9 %');
    expect(el.textContent).toContain('Faux numéro');
    expect(el.textContent).toContain('Motif non renseigné');
    // Paniers → commandes : approximatif, renvoyé à GA4
    expect(el.querySelector('[data-chiffre="paniers"]')!.textContent).toContain('30,0 %');
    expect(el.textContent).toContain('Paniers → commandes (approximatif)');
    expect(el.textContent).toContain("Ce n'est pas le taux de conversion du site");
    expect(el.textContent).toContain('GA4 (phase 7)');
    // Source « direct ou inconnu » expliquée
    expect(el.textContent).toContain('direct ou inconnu');
    expect(el.textContent).toContain("Ce n'est pas une source en soi");
  });

  it('dessine les graphiques en SVG : une barre par point, et les montants négatifs en rouge sous l\'axe', async () => {
    const fixture = await charger('SUPER_ADMIN', []);
    const el: HTMLElement = fixture.nativeElement;
    const graphiques = [...el.querySelectorAll('svg.graphique')];
    expect(graphiques.length).toBe(2);
    expect(graphiques[0].querySelectorAll('rect.barre').length).toBe(3);
    const encaisse = graphiques[1];
    expect(encaisse.querySelectorAll('rect').length).toBe(3);
    expect(encaisse.querySelectorAll('rect.barre--negative').length).toBe(1);
    // Aucune bibliothèque : des éléments SVG natifs, avec un libellé accessible
    expect(graphiques[0].getAttribute('role')).toBe('img');
    expect(graphiques[0].getAttribute('aria-label')).toContain('Commandes par jour');
    // Chaque barre horizontale a une largeur bornée entre 0 et 100
    for (const r of el.querySelectorAll('svg.barre-h rect.plein')) {
      const largeur = Number(r.getAttribute('width'));
      expect(largeur).toBeGreaterThanOrEqual(0);
      expect(largeur).toBeLessThanOrEqual(100);
    }
  });

  it("recharge avec les bornes d'une période choisie et valide les dates personnalisées", async () => {
    const appels: Appels = [];
    const fixture = await charger('ADMIN', appels);
    const el: HTMLElement = fixture.nativeElement;
    const http = TestBed.inject(HttpTestingController);
    const bouton = (texte: string) => [...el.querySelectorAll('button')].find((b) => b.textContent?.trim() === texte) as HTMLButtonElement;

    bouton('7 jours').click();
    await pomperJusquAuRepos({
      fixture,
      repondre: () => {
        const vus = http.match(() => true);
        for (const r of vus) {
          appels.push({ url: r.request.url, params: Object.fromEntries(r.request.params.keys().map((k) => [k, r.request.params.get(k)!])) });
          r.flush(CHIFFRES, { status: 200, statusText: 'OK' });
        }
        return vus.length;
      },
    });
    const derniere = appels[appels.length - 1];
    expect(derniere.params).toEqual(bornesPeriode('7', new Date()));
    expect(bouton('7 jours').getAttribute('aria-pressed')).toBe('true');

    bouton('Dates…').click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el.querySelectorAll('input[type="date"]').length).toBe(2);
  });

  it("calcule les bornes des périodes prédéfinies et formate les taux", () => {
    const jour = new Date(Date.UTC(2026, 10, 30, 15, 0));
    expect(bornesPeriode('7', jour)).toEqual({ du: '2026-11-24', au: '2026-11-30' });
    expect(bornesPeriode('30', jour)).toEqual({ du: '2026-11-01', au: '2026-11-30' });
    expect(bornesPeriode('mois', jour)).toEqual({ du: '2026-11-01', au: '2026-11-30' });
    expect(bornesPeriode('mois-precedent', jour)).toEqual({ du: '2026-10-01', au: '2026-10-31' });
    expect(bornesPeriode('mois-precedent', new Date(Date.UTC(2026, 0, 15)))).toEqual({ du: '2025-12-01', au: '2025-12-31' });
    expect(formaterTaux(4286)).toBe('42,9 %');
    expect(formaterTaux(0)).toBe('0,0 %');
    expect(formaterTaux(10000)).toBe('100,0 %');
  });
});
