import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

interface ChampSuivi {
  cle: string;
  libelle: string;
  exemple: string;
  motif: RegExp;
  format: string;
}

const CHAMPS: ChampSuivi[] = [
  { cle: 'idGoogleTagManager', libelle: 'Google Tag Manager', exemple: 'GTM-ABC1234', motif: /^GTM-[A-Z0-9]{4,12}$/, format: 'GTM- suivi de 4 à 12 lettres majuscules ou chiffres' },
  { cle: 'idGa4', libelle: 'Google Analytics 4 (mesure)', exemple: 'G-ABCDE12345', motif: /^G-[A-Z0-9]{4,15}$/, format: 'G- suivi de 4 à 15 lettres majuscules ou chiffres' },
  { cle: 'idGoogleAds', libelle: 'Google Ads (identifiant de conversion)', exemple: 'AW-123456789', motif: /^AW-[0-9]{6,15}$/, format: 'AW- suivi de 6 à 15 chiffres' },
  { cle: 'libelleConversionAchat', libelle: 'Google Ads (libellé de conversion « achat »)', exemple: 'AbC-dEfGhIjKl', motif: /^.{0,100}$/, format: '100 caractères au plus' },
  { cle: 'idPixelMeta', libelle: 'Pixel Meta', exemple: '123456789012345', motif: /^[0-9]{10,20}$/, format: 'un nombre de 10 à 20 chiffres' },
  { cle: 'codeVerificationGoogle', libelle: 'Code de vérification Google (Search Console)', exemple: 'abc123_-=', motif: /^[A-Za-z0-9_=-]{0,100}$/, format: 'lettres, chiffres, - _ =' },
  { cle: 'codeVerificationMeta', libelle: 'Code de vérification du domaine Meta', exemple: 'abc123xyz', motif: /^[A-Za-z0-9_=-]{0,100}$/, format: 'lettres, chiffres, - _ =' },
  { cle: 'nomConversionHorsLigne', libelle: 'Google Ads (nom de la conversion importée : ventes à la livraison)', exemple: 'Achat à la livraison', motif: /^(?![=+@-]).{0,100}$/, format: '100 caractères au plus, sans commencer par = + - ou @' },
];

/** Suivi publicitaire : identifiants publics (format validé), conversion Google Ads importée, devise et alerte. */
@Component({
  selector: 'bi-section-suivi',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `.mono { font-family: var(--police-mono); } .pb { color: var(--couleur-danger); font-size: var(--taille-sm); }`,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-suivi">
      <h2 id="titre-suivi">Suivi publicitaire</h2>
      <p class="adm-info">Ces identifiants sont publics (ils figurent dans le code des pages). Google Tag Manager est chargé sur les pages publiques ; le pixel Meta seulement après l'accord du visiteur à la publicité. Les clés secrètes (API Conversions) restent dans les variables d'environnement du serveur. Le nom de la conversion doit être écrit exactement comme dans Google Ads.</p>
      @for (c of champs; track c.cle) {
        <label class="adm-etiquette">{{ c.libelle }}
          <input class="adm-saisie mono" [name]="c.cle" autocomplete="off" autocapitalize="none" spellcheck="false" maxlength="100" [placeholder]="c.exemple"
                 [ngModel]="f[c.cle]" (ngModelChange)="f[c.cle] = $event" />
          @if (invalide(c)) { <span class="pb" role="alert">Format attendu : {{ c.format }}.</span> }
        </label>
      }
      <h3>Devise des montants envoyés</h3>
      <p class="adm-info">Gardez le franc CFA. L'euro ne sert que si une régie refusait le XOF : les montants sont alors convertis à la parité fixe (1 € = 655,957 XOF), arrondis au centime. La boutique, les factures et les flux produits restent en FCFA.</p>
      <label class="adm-etiquette">Meta (pixel et API Conversions)
        <select class="adm-saisie" name="deviseMeta" [(ngModel)]="deviseMeta">
          <option value="XOF">Franc CFA (XOF)</option>
          <option value="EUR">Euro (EUR), en secours</option>
        </select>
      </label>
      <label class="adm-etiquette">Google (Analytics, Ads, fichier d'import)
        <select class="adm-saisie" name="deviseGoogle" [(ngModel)]="deviseGoogle">
          <option value="XOF">Franc CFA (XOF)</option>
          <option value="EUR">Euro (EUR), en secours</option>
        </select>
      </label>
      <label class="adm-etiquette">Alerte par e-mail si des conversions sont en échec depuis (heures)
        <input class="adm-saisie" name="delaiAlerte" type="number" inputmode="numeric" min="1" max="168" required [(ngModel)]="delaiAlerte" />
        @if (delaiInvalide()) { <span class="pb" role="alert">Un nombre entier de 1 à 168.</span> }
      </label>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()" [disabled]="aDesErreurs() || delaiInvalide()">Enregistrer le suivi</button></div>
    </form>
  `,
})
export class SectionSuivi implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected readonly champs = CHAMPS;
  protected f: Record<string, string> = {};
  protected deviseMeta: 'XOF' | 'EUR' = 'XOF';
  protected deviseGoogle: 'XOF' | 'EUR' = 'XOF';
  protected delaiAlerte: number | null = 6;

  ngOnInit(): void {
    const s = this.p().suivi as unknown as Record<string, string | null>;
    this.f = Object.fromEntries(CHAMPS.map((c) => [c.cle, s[c.cle] ?? '']));
    const suivi = this.p().suivi;
    this.deviseMeta = suivi.deviseMeta ?? 'XOF';
    this.deviseGoogle = suivi.deviseGoogle ?? 'XOF';
    this.delaiAlerte = suivi.delaiAlerteConversionsHeures ?? 6;
  }

  protected delaiInvalide(): boolean {
    const d = this.delaiAlerte;
    return d === null || !Number.isInteger(d) || d < 1 || d > 168;
  }

  protected invalide(c: ChampSuivi): boolean {
    const v = (this.f[c.cle] ?? '').trim();
    return v !== '' && !c.motif.test(v);
  }

  protected aDesErreurs(): boolean {
    return CHAMPS.some((c) => this.invalide(c));
  }

  protected enregistrer(): void {
    if (this.aDesErreurs() || this.delaiInvalide()) return;
    this.sauver.emit({
      section: 'suivi',
      corps: {
        ...Object.fromEntries(CHAMPS.map((c) => [c.cle, (this.f[c.cle] ?? '').trim()])),
        deviseMeta: this.deviseMeta,
        deviseGoogle: this.deviseGoogle,
        delaiAlerteConversionsHeures: this.delaiAlerte,
      },
    });
  }
}
