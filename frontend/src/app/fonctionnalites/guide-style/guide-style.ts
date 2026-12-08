import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';

import { SeoService } from '../../noyau/seo/seo.service';
import { Badge, TypeBadge } from '../../partage/composants/badge/badge';
import { Bouton, TailleBouton, VarianteBouton } from '../../partage/composants/bouton/bouton';
import { Champ } from '../../partage/composants/champ/champ';
import { Prix } from '../../partage/composants/prix/prix';
import { Squelette } from '../../partage/composants/squelette/squelette';
import { contraste, formaterContraste } from '../../partage/outils/contraste';
import { COULEURS, Couleur, PAIRES } from './couleurs';

interface Nuance {
  jeton: string;
  valeur: string;
  /** Contraste WCAG calculé, avec la couleur indiquée. */
  contraste?: string;
}

interface GroupeNuances {
  titre: string;
  nuances: Nuance[];
}

/** Nuance affichée ; le contraste est calculé avec la couleur donnée. */
function nuance(jeton: string, couleur: Couleur, avec?: Couleur, libelle?: string): Nuance {
  return {
    jeton,
    valeur: COULEURS[couleur],
    contraste: avec && `${formaterContraste(contraste(COULEURS[couleur], COULEURS[avec]))} ${libelle}`,
  };
}

/**
 * Vitrine du système de design : jetons et composants de base.
 * Page de travail, non indexée.
 */
@Component({
  selector: 'bi-guide-style',
  imports: [Badge, Bouton, Champ, Prix, Squelette, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './guide-style.html',
  styleUrl: './guide-style.scss',
})
export class GuideStyle {
  protected readonly groupesNuances: GroupeNuances[] = [
    {
      titre: 'Neutres (graphite)',
      nuances: [
        nuance('--couleur-fond', 'fond'),
        nuance('--couleur-surface', 'surface'),
        nuance('--couleur-surface-alt', 'surfaceAlt'),
        nuance('--couleur-bordure', 'bordure'),
        nuance('--couleur-bordure-champ', 'bordureChamp', 'surface', 'sur blanc'),
        nuance('--couleur-texte-secondaire', 'texteSecondaire', 'fond', 'sur le fond'),
        nuance('--couleur-texte', 'texte', 'fond', 'sur le fond'),
        nuance('--couleur-sombre', 'sombre', 'surface', 'avec du blanc'),
      ],
    },
    {
      titre: 'Accent (bleu)',
      nuances: [
        nuance('--couleur-accent', 'accent', 'surface', 'avec du blanc'),
        nuance('--couleur-accent-survol', 'accentSurvol', 'surface', 'avec du blanc'),
        nuance('--couleur-accent-leger', 'accentLeger', 'texte', 'avec le texte'),
        { ...nuance('--couleur-accent-decor', 'accentDecor'), contraste: 'décor sans texte' },
      ],
    },
    {
      titre: 'États',
      nuances: [
        nuance('--couleur-succes', 'succes', 'succesFond', 'sur son fond'),
        nuance('--couleur-alerte', 'alerte', 'alerteFond', 'sur son fond'),
        nuance('--couleur-promo', 'promo', 'surface', 'avec du blanc'),
        nuance('--couleur-promo-fonce', 'promoFonce', 'promoFond', 'sur son fond'),
        nuance('--couleur-info', 'info', 'infoFond', 'sur son fond'),
        nuance('--couleur-reconditionne', 'reconditionne', 'reconditionneFond', 'sur son fond'),
      ],
    },
  ];

  protected readonly paires = PAIRES.map((paire) => {
    const valeur = contraste(COULEURS[paire.texte], COULEURS[paire.fond]);
    return {
      usage: paire.usage,
      texte: COULEURS[paire.texte],
      fond: COULEURS[paire.fond],
      valeur: formaterContraste(valeur),
      minimum: String(paire.minimum).replace('.', ','),
      conforme: valeur >= paire.minimum,
    };
  });

  protected readonly tailles = [
    { jeton: '--taille-4xl', usage: 'Titre de page (h1)' },
    { jeton: '--taille-3xl', usage: 'Titre de section (h2)' },
    { jeton: '--taille-2xl', usage: 'Sous-section (h3)' },
    { jeton: '--taille-xl', usage: 'Prix sur une carte' },
    { jeton: '--taille-lg', usage: 'Chapeau' },
    { jeton: '--taille-base', usage: 'Texte courant (16 px)' },
    { jeton: '--taille-sm', usage: 'Caractéristiques, méta' },
    { jeton: '--taille-xs', usage: 'Badges, mentions' },
  ];

  protected readonly espaces = [1, 2, 3, 4, 5, 6, 8, 10, 12, 16];
  protected readonly rayons = ['--rayon-1', '--rayon-2', '--rayon-3'];
  protected readonly ombres = ['--ombre-1', '--ombre-2'];

  protected readonly variantesBouton: VarianteBouton[] = [
    'principal',
    'secondaire',
    'contour',
    'fantome',
    'danger',
  ];
  protected readonly taillesBouton: TailleBouton[] = ['sm', 'md', 'lg'];

  protected readonly badges: { type: TypeBadge; texte: string }[] = [
    { type: 'neuf', texte: 'Neuf' },
    { type: 'reconditionne', texte: 'Reconditionné' },
    { type: 'occasion', texte: 'Occasion' },
    { type: 'promo', texte: 'Promo' },
    { type: 'stock', texte: 'En stock' },
    { type: 'stock-faible', texte: 'Plus que 2' },
    { type: 'rupture', texte: 'Rupture' },
    { type: 'info', texte: 'Livraison 24 h' },
  ];

  /** Carte : 4 caractéristiques au plus, libellés courts, une ligne chacune. */
  protected readonly caracteristiques = [
    ['CPU', 'AMD Ryzen 7 7735HS · 8 cœurs · 4,75 GHz'],
    ['RAM', '16 Go DDR5-4800'],
    ['SSD', '512 Go NVMe PCIe 4.0'],
    ['GPU', 'RTX 4050 · 6 Go · 140 W'],
  ];

  protected readonly chargement = signal(false);
  protected readonly telephone = new FormControl('77 123 45 67', { nonNullable: true });
  protected readonly email = new FormControl('awa.ndiaye@', { nonNullable: true });
  protected readonly desactive = new FormControl({ value: 'CMD-2026-000123', disabled: true });

  constructor() {
    inject(SeoService).definirPage({ titre: 'Guide de style', indexable: false });
  }

  protected basculerChargement(): void {
    this.chargement.set(true);
    setTimeout(() => this.chargement.set(false), 1500);
  }
}
