import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

const RESEAUX: { cle: string; libelle: string }[] = [
  { cle: 'facebook', libelle: 'Facebook' },
  { cle: 'instagram', libelle: 'Instagram' },
  { cle: 'tiktok', libelle: 'TikTok' },
  { cle: 'youtube', libelle: 'YouTube' },
  { cle: 'x', libelle: 'X (Twitter)' },
  { cle: 'linkedin', libelle: 'LinkedIn' },
];

/** Téléphone, WhatsApp, e-mail, adresse, horaires affichés et réseaux sociaux. */
@Component({
  selector: 'bi-section-coordonnees',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-coordonnees">
      <h2 id="titre-coordonnees">Coordonnées</h2>
      <p class="adm-info">Affichées dans l'en-tête, le pied de page, la page contact et les données structurées pour Google.</p>
      <label class="adm-etiquette">Téléphone
        <input class="adm-saisie" name="telephone" type="tel" inputmode="tel" autocomplete="off" maxlength="20" placeholder="77 123 45 67" [(ngModel)]="f.telephone" />
        <small>Numéro sénégalais : le serveur le met au format international (+221…).</small>
      </label>
      <label class="adm-etiquette">WhatsApp
        <input class="adm-saisie" name="whatsapp" type="tel" inputmode="tel" autocomplete="off" maxlength="20" placeholder="77 123 45 67" [(ngModel)]="f.whatsapp" />
        <small>Le bouton WhatsApp du site ouvre directement une conversation avec ce numéro.</small>
      </label>
      <label class="adm-etiquette">E-mail de contact
        <input class="adm-saisie" name="email" type="email" inputmode="email" autocomplete="off" autocapitalize="none" maxlength="254" [(ngModel)]="f.email" />
      </label>
      <label class="adm-etiquette">Adresse (affichée)
        <input class="adm-saisie" name="adresse" autocomplete="off" maxlength="255" placeholder="Avenue Cheikh Anta Diop, Dakar" [(ngModel)]="f.adresse" />
      </label>
      <label class="adm-etiquette">Horaires (affichés)
        <input class="adm-saisie" name="horaires" autocomplete="off" maxlength="255" placeholder="Lun.–sam. 9 h–19 h" [(ngModel)]="f.horaires" />
        <small>Texte libre. Les horaires structurés pour Google se règlent dans « Boutique physique ».</small>
      </label>
      <fieldset class="adm-formulaire">
        <legend>Réseaux sociaux</legend>
        @for (r of reseaux; track r.cle) {
          <label class="adm-etiquette">{{ r.libelle }}
            <input class="adm-saisie" [name]="'reseau-' + r.cle" type="url" inputmode="url" autocomplete="off" autocapitalize="none" maxlength="300"
                   placeholder="https://…" [(ngModel)]="f.reseaux[r.cle]" />
          </label>
        }
      </fieldset>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer les coordonnées</button></div>
    </form>
  `,
})
export class SectionCoordonnees implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected readonly reseaux = RESEAUX;
  protected f = { telephone: '', whatsapp: '', email: '', adresse: '', horaires: '', reseaux: {} as Record<string, string> };

  ngOnInit(): void {
    const c = this.p().coordonnees;
    this.f = {
      telephone: c.telephone ?? '', whatsapp: c.whatsapp ?? '', email: c.email ?? '', adresse: c.adresse ?? '', horaires: c.horaires ?? '',
      reseaux: { ...c.reseauxSociaux },
    };
  }

  protected enregistrer(): void {
    this.sauver.emit({
      section: 'coordonnees',
      corps: {
        telephone: this.f.telephone.trim(), whatsapp: this.f.whatsapp.trim(), email: this.f.email.trim(),
        adresse: this.f.adresse.trim(), horaires: this.f.horaires.trim(),
        reseauxSociaux: Object.fromEntries(Object.entries(this.f.reseaux).map(([k, v]) => [k, (v ?? '').trim()]).filter(([, v]) => v)),
      },
    });
  }
}
