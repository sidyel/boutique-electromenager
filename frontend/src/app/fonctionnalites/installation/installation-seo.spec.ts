import { ParametresPublics } from '../../noyau/api/modeles';
import { PageInstallationDonnees } from '../../noyau/installation/modeles-installation';
import { entrepriseLocale, pageQuestions, serviceInstallation } from '../../noyau/seo/donnees-structurees';
import { TOUTES_LES_QUESTIONS } from '../faq/questions-faq';
import { questionsInstallation } from './questions-installation';

const URL = 'https://boutique.sn';

function donnees(zone: string, deplacement: number, delai: number): PageInstallationDonnees {
  return {
    service: { slug: 'installation-split', nom: 'Installation split', description: 'Pose complète', inclus: '3 m de liaison', prix: 35_000, dureeCreneaux: 1, garantieMois: 12 },
    zone: { slug: zone.toLowerCase(), nom: zone, quartiers: ['Médina'], delaiInstallationJours: delai, delaiLivraisonJours: 1, deplacement },
    autresZones: [],
    autresServices: [],
  };
}

describe('pages d’installation : contenu et JSON-LD', () => {
  it('le contenu change avec la zone : déplacement et délai viennent des réglages', () => {
    const dakar = questionsInstallation(donnees('Dakar', 0, 1)).map((q) => q.reponse).join(' ');
    const thies = questionsInstallation(donnees('Thiès', 10_000, 4)).map((q) => q.reponse).join(' ');
    expect(dakar).toContain('pas facturé');
    expect(thies).toContain('déplacement de');
    expect(thies).toContain('4 jours');
    expect(dakar).not.toEqual(thies);
  });

  it('le Service porte la zone, le prix en FCFA et le fournisseur', () => {
    const ld = serviceInstallation({ nom: 'Installation split', description: 'Pose', prix: 35_000 }, 'Dakar', '/installation/installation-split/dakar', URL);
    expect(ld['@type']).toBe('Service');
    expect(ld['areaServed']).toEqual({ '@type': 'AdministrativeArea', name: 'Dakar' });
    expect(ld['offers']).toMatchObject({ price: 35_000, priceCurrency: 'XOF' });
    expect(ld['provider']).toEqual({ '@id': `${URL}/#organisation` });
  });

  it('l’entreprise locale liste le téléphone, les horaires et les zones desservies', () => {
    const parametres = {
      telephone: '+221338000000',
      logoUrl: null,
      adresseStructuree: null,
      boutiquePhysique: { latitude: null, longitude: null, horaires: [{ jours: ['MONDAY', 'TUESDAY'], ouverture: '08:30', fermeture: '18:00' }] },
    } as unknown as ParametresPublics;
    const ld = entrepriseLocale(parametres, 'Boutique', URL, ['Dakar', 'Thiès']);
    expect(ld['@type']).toBe('LocalBusiness');
    expect(ld['telephone']).toBe('+221338000000');
    expect(ld['areaServed']).toHaveLength(2);
    expect(JSON.stringify(ld['openingHoursSpecification'])).toContain('08:30');
  });

  it('la FAQ structurée reprend exactement les questions affichées, et rien sans question', () => {
    const ld = pageQuestions(TOUTES_LES_QUESTIONS)!;
    const noms = (ld['mainEntity'] as { name: string }[]).map((q) => q.name);
    expect(noms).toEqual(TOUTES_LES_QUESTIONS.map((q) => q.question));
    expect(pageQuestions([])).toBeNull();
  });

  it('la FAQ couvre garantie, délais, installation, paiement en plusieurs fois, devis et après-vente', () => {
    const texte = TOUTES_LES_QUESTIONS.map((q) => `${q.question} ${q.reponse}`).join(' ').toLowerCase();
    for (const mot of ['garantie', 'délai', 'installation', 'plusieurs fois', 'devis', 'après-vente']) {
      expect(texte).toContain(mot);
    }
  });
});
