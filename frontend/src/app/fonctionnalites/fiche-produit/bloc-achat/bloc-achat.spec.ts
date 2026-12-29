import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FicheProduit, InstallationProduit, VarianteFiche } from '../../../noyau/api/modeles';
import { BlocAchat } from './bloc-achat';

function installation(prestationId: number, nom: string, prix: number): InstallationProduit {
  return { prestationId, nom, description: null, inclus: '3 m de liaison', prix, garantieMois: 12, dureeCreneaux: 1, obligatoire: false };
}

const POSE_15 = installation(1, "Installation split mural jusqu'à 1,5 CV", 45_000);
const POSE_25 = installation(2, 'Installation split mural de 2 à 2,5 CV', 60_000);

function variante(id: number, libelle: string, pose: InstallationProduit | null | undefined): VarianteFiche {
  const v: VarianteFiche = {
    id, sku: `CLIM-${id}`, libelle, attributs: { puissance: libelle }, prix: 400_000, prixBarre: null, reduction: null,
    disponibilite: 'EN_STOCK', poidsGrammes: null, caracteristiques: [], gtin: null, mpn: null,
  };
  if (pose !== undefined) v.installation = pose;
  return v;
}

function fiche(variantes: VarianteFiche[]): FicheProduit {
  return {
    id: 1, slug: 'split-test', nom: 'Split test', descriptionCourte: null, descriptionLongue: null, etat: 'NEUF',
    garantieMois: 12, gtin: null, mpn: null, metaTitre: null, metaDescription: null,
    marque: { nom: 'Marque', slug: 'marque', logoUrl: null }, categorie: { nom: 'Split', slug: 'split' }, filAriane: [],
    prixMinimum: 400_000, disponibilite: 'EN_STOCK', noteMoyenne: null, nombreAvis: 0, variantes, medias: [],
    caracteristiques: [], installation: POSE_15,
  } as FicheProduit;
}

describe('BlocAchat : installation de la puissance choisie', () => {
  async function afficher(variantes: VarianteFiche[], choisie: VarianteFiche): Promise<string> {
    TestBed.configureTestingModule({
      imports: [BlocAchat],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    await TestBed.compileComponents();
    const fixture = TestBed.createComponent(BlocAchat);
    fixture.componentRef.setInput('fiche', fiche(variantes));
    fixture.componentRef.setInput('variante', choisie);
    fixture.componentRef.setInput('nom', 'Marque Split test');
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ');
  }

  it('affiche le prix de pose de la variante choisie, pas celui du produit', async () => {
    const v25 = variante(2, '2,5 CV', POSE_25);
    const texte = await afficher([variante(1, '1,5 CV', POSE_15), v25], v25);
    expect(texte).toContain('(+ 60 000 FCFA)');
    expect(texte).toContain('Installation split mural de 2 à 2,5 CV');
    expect(texte).not.toContain('45 000');
  });

  it('puissance sans installation en ligne : le dit et propose WhatsApp', async () => {
    const v3 = variante(3, '3 CV', null);
    const texte = await afficher([variante(1, '1,5 CV', POSE_15), v3], v3);
    expect(texte).toContain("L'installation n'est pas proposée en ligne pour cette puissance.");
    expect(texte).not.toContain("Ajouter l'installation");
  });

  it("réponse d'avant la V63 (sans installation par variante) : celle du produit", async () => {
    const ancienne = variante(1, '1,5 CV', undefined);
    expect(await afficher([ancienne], ancienne)).toContain('(+ 45 000 FCFA)');
  });
});

describe('BlocAchat : vente sur commande', () => {
  async function afficher(v: VarianteFiche): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [BlocAchat],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    await TestBed.compileComponents();
    const fixture = TestBed.createComponent(BlocAchat);
    fixture.componentRef.setInput('fiche', fiche([v]));
    fixture.componentRef.setInput('variante', v);
    fixture.componentRef.setInput('nom', 'Marque Split test');
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('sur commande : annonce le délai après l’acompte et laisse ajouter au panier', async () => {
    const v = { ...variante(1, '1,5 CV', POSE_15), disponibilite: 'SUR_COMMANDE' as const, delaiSurCommandeJours: 21 };
    const element = await afficher(v);
    const texte = element.textContent!.replace(/\s+/g, ' ');
    expect(texte).toContain('Sur commande, livré en 21 jours après l’acompte');
    expect(texte).toContain('Rien à payer à la commande');
    expect(texte).not.toContain('Rupture de stock');
    const bouton = [...element.querySelectorAll('button')].find((b) => b.textContent!.includes('Ajouter au panier'))!;
    expect(bouton.disabled).toBe(false);
  });

  it('cochée sans moyen d’encaisser l’acompte : rupture, avec un lien « Demander un devis »', async () => {
    const v = { ...variante(1, '1,5 CV', POSE_15), disponibilite: 'RUPTURE' as const, surCommandeSurDevis: true };
    const element = await afficher(v);
    const lien = [...element.querySelectorAll('a')].find((a) => a.textContent!.includes('Demander un devis'));
    expect(lien?.getAttribute('href')).toContain('/demande-de-devis');
    const bouton = [...element.querySelectorAll('button')].find((b) => b.textContent!.includes('Ajouter au panier'))!;
    expect(bouton.disabled).toBe(true);
  });
});
