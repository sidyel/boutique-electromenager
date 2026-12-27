import { ComponentFixture, TestBed } from '@angular/core/testing';

import { MediaFiche } from '../../../noyau/api/modeles';
import { Galerie, ZOOM, facteurZoom } from './galerie';

describe('facteurZoom : jamais plus de pixels affichés que la photo n’en a', () => {
  it('borne le zoom par la taille réelle de la photo, dans un cadre de 544 px', () => {
    expect(facteurZoom({ largeur: 1600, hauteur: 1600 }, 544, 544)).toBe(ZOOM);
    expect(facteurZoom({ largeur: 800, hauteur: 800 }, 544, 544)).toBeCloseTo(1.47, 2);
    // 600 px : à peine plus grand que le cadre, la loupe n'apporterait que du flou
    expect(facteurZoom({ largeur: 600, hauteur: 600 }, 544, 544)).toBe(1);
  });

  it('tient compte de la photo contenue dans le cadre (côté limitant)', () => {
    // Photo en largeur 1200 × 600 dans un cadre carré : affichée 544 × 272, facteur 2,2 borné à 2
    expect(facteurZoom({ largeur: 1200, hauteur: 600 }, 544, 544)).toBe(ZOOM);
    // Photo en hauteur 600 × 1000 : affichée 326 × 544, facteur 1,84
    expect(facteurZoom({ largeur: 600, hauteur: 1000 }, 544, 544)).toBeCloseTo(1.84, 2);
  });

  it('pas de zoom si la taille est inconnue ou si la photo n’a pas pu être chargée', () => {
    expect(facteurZoom(undefined, 544, 544)).toBe(1);
    expect(facteurZoom({ largeur: 0, hauteur: 0 }, 544, 544)).toBe(1);
    expect(facteurZoom({ largeur: 1600, hauteur: 1600 }, 0, 0)).toBe(1);
  });
});

describe('galerie : loupe et plein écran', () => {
  const PHOTO: MediaFiche = {
    id: 1, type: 'IMAGE', url: '/images/demo/photo.svg', urlMiniature: null, texteAlternatif: 'Split de face',
    principal: true, varianteId: null, idYoutube: null,
  };
  type Interne = { noterTaille(id: number, largeur: number, hauteur: number): void };

  let restaurer: (() => void)[] = [];

  beforeEach(() => {
    // jsdom ne calcule aucune mise en page : cadre de 544 × 544 px, comme sur ordinateur
    const rect = Element.prototype.getBoundingClientRect;
    Element.prototype.getBoundingClientRect = () =>
      ({ left: 0, top: 0, width: 544, height: 544, right: 544, bottom: 544, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect;
    const largeur = Object.getOwnPropertyDescriptor(Element.prototype, 'clientWidth')!;
    const hauteur = Object.getOwnPropertyDescriptor(Element.prototype, 'clientHeight')!;
    Object.defineProperty(Element.prototype, 'clientWidth', { configurable: true, get: () => 544 });
    Object.defineProperty(Element.prototype, 'clientHeight', { configurable: true, get: () => 544 });
    const showModal = HTMLDialogElement.prototype.showModal;
    HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
      this.setAttribute('open', '');
    };
    // Ni défilement ni scrollTo dans jsdom
    const scrollTo = Element.prototype.scrollTo;
    Element.prototype.scrollTo = () => undefined;
    restaurer = [
      () => (Element.prototype.scrollTo = scrollTo),
      () => (Element.prototype.getBoundingClientRect = rect),
      () => Object.defineProperty(Element.prototype, 'clientWidth', largeur),
      () => Object.defineProperty(Element.prototype, 'clientHeight', hauteur),
      () => (HTMLDialogElement.prototype.showModal = showModal),
    ];
  });

  afterEach(() => restaurer.forEach((r) => r()));

  function monter(): { fixture: ComponentFixture<Galerie>; el: HTMLElement; interne: Interne } {
    const fixture = TestBed.createComponent(Galerie);
    fixture.componentRef.setInput('medias', [PHOTO]);
    fixture.componentRef.setInput('nom', 'Split');
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement, interne: fixture.componentInstance as unknown as Interne };
  }

  function survolerALaSouris(cadre: HTMLElement): void {
    for (const type of ['pointerenter', 'pointermove']) {
      cadre.dispatchEvent(Object.assign(new Event(type), { pointerType: 'mouse', clientX: 272, clientY: 272 }));
    }
  }

  async function ouvrirPleinEcran(fixture: ComponentFixture<Galerie>, cadre: HTMLElement): Promise<HTMLElement> {
    cadre.click();
    fixture.detectChanges();
    await new Promise((fin) => setTimeout(fin, 50));
    fixture.detectChanges();
    return fixture.nativeElement.querySelector('dialog.plein-ecran') as HTMLElement;
  }

  it('grande photo : loupe ×2 au survol et agrandissement en plein écran', async () => {
    const { fixture, el, interne } = monter();
    interne.noterTaille(PHOTO.id, 1600, 1600);
    const cadre = el.querySelector('.diapo__cadre--image') as HTMLElement;

    survolerALaSouris(cadre);
    fixture.detectChanges();
    expect(cadre.classList).toContain('diapo__cadre--loupe');
    expect(cadre.style.getPropertyValue('--zoom')).toBe('2');

    const dialogue = await ouvrirPleinEcran(fixture, cadre);
    const zone = dialogue.querySelector('.zone-zoom') as HTMLElement;
    expect(zone.classList).not.toContain('zone-zoom--fixe');
    zone.click();
    fixture.detectChanges();
    expect(zone.classList).toContain('zone-zoom--agrandie');
  });

  it('photo de 600 px : pas de loupe, mais le bouton (clavier, toucher) ouvre toujours le plein écran', async () => {
    const { fixture, el, interne } = monter();
    interne.noterTaille(PHOTO.id, 600, 600);
    const cadre = el.querySelector('.diapo__cadre--image') as HTMLElement;
    // Un vrai bouton : atteint à la touche Tab, activé par Entrée ou Espace
    expect(cadre.tagName).toBe('BUTTON');
    expect(cadre.getAttribute('type')).toBe('button');

    survolerALaSouris(cadre);
    fixture.detectChanges();
    expect(cadre.classList).not.toContain('diapo__cadre--loupe');

    const dialogue = await ouvrirPleinEcran(fixture, cadre);
    expect(dialogue?.hasAttribute('open')).toBe(true);
    const zone = dialogue.querySelector('.zone-zoom') as HTMLElement;
    expect(zone.classList).toContain('zone-zoom--fixe');
    zone.click();
    fixture.detectChanges();
    expect(zone.classList).not.toContain('zone-zoom--agrandie');
    // Fermeture toujours possible
    expect(dialogue.querySelector('.plein-ecran__fermer')).not.toBeNull();
  });

  it('photo complète impossible à charger : fiche utilisable, sans loupe', async () => {
    const { fixture, el } = monter();
    const cadre = el.querySelector('.diapo__cadre--image') as HTMLElement;

    const dialogue = await ouvrirPleinEcran(fixture, cadre);
    const photo = dialogue.querySelector('.zone-zoom img') as HTMLImageElement;
    photo.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(dialogue.querySelector('.zone-zoom')!.classList).toContain('zone-zoom--fixe');

    survolerALaSouris(cadre);
    fixture.detectChanges();
    expect(cadre.classList).not.toContain('diapo__cadre--loupe');
  });
});
