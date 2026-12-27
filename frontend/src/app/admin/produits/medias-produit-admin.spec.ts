import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { MediasProduitAdmin, reordonner } from './medias-produit-admin';

describe('reordonner', () => {
  it('déplace un élément vers le haut ou le bas', () => {
    expect(reordonner([1, 2, 3, 4], 2, 0)).toEqual([3, 1, 2, 4]);
    expect(reordonner([1, 2, 3, 4], 0, 1)).toEqual([2, 1, 3, 4]);
  });

  it('ignore les positions hors limites sans modifier la liste', () => {
    const ids = [1, 2];
    expect(reordonner(ids, 0, 5)).toBe(ids);
    expect(reordonner(ids, -1, 0)).toBe(ids);
  });
});

describe('photos du produit : avertissement d’une photo un peu petite', () => {
  const DONNEES = {
    produitId: 7, slug: 'split', nom: 'Split', actif: false, nombreImages: 0, maxImages: 15, nombreVideos: 0,
    maxVideos: 1, texteAlternatifSuggere: 'Split', medias: [], avertissements: [],
  };

  async function stabiliser(fixture: ComponentFixture<MediasProduitAdmin>): Promise<void> {
    for (let i = 0; i < 10; i++) await Promise.resolve();
    fixture.detectChanges();
  }

  it('affiche l’avertissement renvoyé par le serveur, sans erreur, et l’efface à l’action suivante', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(MediasProduitAdmin);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/admin/produits/7/medias').flush(DONNEES);
    await stabiliser(fixture);
    const el = fixture.nativeElement as HTMLElement;
    const composant = fixture.componentInstance as unknown as { ajouterYoutube(): Promise<void> };

    const envoi = composant.ajouterYoutube();
    await stabiliser(fixture);
    const texte = 'Fichier n° 1 (petite.jpg) : Photo un peu petite : le zoom sera moins net. 800 px conseillés.';
    http.expectOne('/api/admin/produits/7/medias/youtube').flush({ ...DONNEES, avertissements: [texte] });
    await envoi;
    await stabiliser(fixture);
    expect(el.querySelector('.adm-alerte')?.textContent).toBe(texte);
    expect(el.querySelector('.adm-alerte')?.getAttribute('role')).toBe('status');
    expect(el.querySelector('.adm-erreur')).toBeNull();

    const suivant = composant.ajouterYoutube();
    await stabiliser(fixture);
    http.expectOne('/api/admin/produits/7/medias/youtube').flush(DONNEES);
    await suivant;
    await stabiliser(fixture);
    expect(el.querySelector('.adm-alerte')).toBeNull();
  });
});
