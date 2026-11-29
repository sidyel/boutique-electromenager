import { ChangeDetectionStrategy, Component, OnInit, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { ApercuFacture, MentionsFacture } from './modeles-parametres';

const URL = '/api/admin/parametres/facturation';

/**
 * Mentions légales des factures et régime de TVA. Elles sont copiées sur chaque facture à son émission : les modifier ne
 * change jamais une facture déjà émise. L'enregistrement demande le code de l'application d'authentification.
 */
@Component({
  selector: 'bi-section-facturation',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .facture { padding: var(--espace-4); border: 2px dashed var(--couleur-bordure); background: var(--couleur-surface); display: flex; flex-direction: column; gap: var(--espace-2); overflow-wrap: anywhere; }
    .facture__marque { align-self: flex-start; padding: var(--espace-1) var(--espace-3); background: var(--couleur-accent); color: var(--couleur-surface); font-weight: 700; letter-spacing: .08em; }
    .facture dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: var(--espace-1) var(--espace-3); margin: 0; }
    .facture dt { color: var(--couleur-texte-secondaire); }
    .facture dd { margin: 0; }
    .facture__manque { color: var(--couleur-danger); font-style: italic; }
    .facture table { width: 100%; border-collapse: collapse; font-family: var(--police-mono); font-size: var(--taille-sm); }
    .facture td { padding: var(--espace-1) 0; }
    .facture td:last-child { text-align: end; }
    .mono { font-family: var(--police-mono); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-facturation">
      <h2 id="titre-facturation">Facturation et TVA</h2>
      <p class="adm-info">Mentions imprimées sur les factures. Elles sont figées à l'émission : modifier ces champs ne change jamais une facture déjà émise. Le code de votre application d'authentification sera demandé à l'enregistrement.</p>
      @if (manquantes().length) {
        <p class="adm-alerte" role="status">Mentions obligatoires manquantes : {{ manquantes().join(', ') }}. Le serveur refuse de démarrer en production tant qu'elles sont vides.</p>
      }
      <label class="adm-etiquette">Raison sociale
        <input class="adm-saisie" name="raisonSociale" maxlength="160" autocomplete="off" [(ngModel)]="f.raisonSociale" />
      </label>
      <label class="adm-etiquette">NINEA
        <input class="adm-saisie mono" name="ninea" maxlength="40" autocomplete="off" [(ngModel)]="f.ninea" />
      </label>
      <label class="adm-etiquette">RCCM
        <input class="adm-saisie mono" name="rccm" maxlength="60" autocomplete="off" [(ngModel)]="f.rccm" />
      </label>
      <label class="adm-etiquette">Adresse du siège social
        <input class="adm-saisie" name="adresseSiege" maxlength="255" autocomplete="off" [(ngModel)]="f.adresseSiege" />
      </label>
      <label class="adm-etiquette">Régime de TVA
        <select class="adm-saisie" name="regime" [(ngModel)]="f.regimeTva">
          <option value="NON_APPLICABLE">TVA non applicable</option>
          <option value="ASSUJETTI">Assujetti à la TVA</option>
        </select>
        <small>À confirmer avec le comptable avant la première vente.</small>
      </label>
      @if (f.regimeTva === 'ASSUJETTI') {
        <label class="adm-etiquette">Taux de TVA (%)
          <input class="adm-saisie" name="taux" type="number" inputmode="decimal" min="0" max="100" step="0.01" required [(ngModel)]="tauxPourcent" />
        </label>
      }
      <label class="adm-etiquette">Mention imprimée sur la facture
        <input class="adm-saisie" name="mentionTva" maxlength="255" required autocomplete="off" [(ngModel)]="f.mentionTva" />
      </label>
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      <div class="adm-actions">
        <button biBouton type="button" variante="contour" [chargement]="apercuEnCours()" (click)="voirApercu()">Voir l'aperçu</button>
        <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer (code demandé)</button>
      </div>
    </form>

    @if (apercu(); as a) {
      <section class="adm-carte" aria-labelledby="titre-apercu" aria-live="polite">
        <h2 id="titre-apercu">Aperçu de l'en-tête d'une facture</h2>
        <div class="facture">
          <span class="facture__marque">{{ a.marque }}</span>
          <p><strong>Facture</strong> — {{ a.numero }}</p>
          <dl>
            <dt>Vendeur</dt><dd>@if (a.raisonSociale) { {{ a.raisonSociale }} } @else { <span class="facture__manque">raison sociale à renseigner</span> }</dd>
            <dt>NINEA</dt><dd>@if (a.ninea) { <span class="mono">{{ a.ninea }}</span> } @else { <span class="facture__manque">à renseigner</span> }</dd>
            <dt>RCCM</dt><dd>@if (a.rccm) { <span class="mono">{{ a.rccm }}</span> } @else { <span class="facture__manque">à renseigner</span> }</dd>
            <dt>Siège</dt><dd>@if (a.adresseSiege) { {{ a.adresseSiege }} } @else { <span class="facture__manque">à renseigner</span> }</dd>
          </dl>
          <table>
            <tbody>
              <tr><td>{{ a.libelleArticle }}</td><td>{{ a.totalTtc | prixFcfa }}</td></tr>
              <tr><td>Total HT</td><td>{{ a.totalHt | prixFcfa }}</td></tr>
              @if (a.regimeTva === 'ASSUJETTI') { <tr><td>TVA {{ a.tauxTvaBp / 100 }} %</td><td>{{ a.totalTva | prixFcfa }}</td></tr> }
              <tr><td><strong>Total TTC</strong></td><td><strong>{{ a.totalTtc | prixFcfa }}</strong></td></tr>
            </tbody>
          </table>
          <p>{{ a.mentionTva }}</p>
        </div>
        <p class="adm-info">Exemple non émis : aucun numéro de facture n'est consommé, rien n'est enregistré.</p>
      </section>
    }
  `,
})
export class SectionFacturation implements OnInit {
  private readonly api = inject(ApiAdminService);

  /** Les mentions ont changé : la page recharge les paramètres (points de préparation). */
  readonly rechargement = output<void>();

  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly apercuEnCours = signal(false);
  protected readonly apercu = signal<ApercuFacture | null>(null);
  protected readonly manquantes = signal<string[]>([]);
  protected f = { raisonSociale: '', ninea: '', rccm: '', adresseSiege: '', regimeTva: 'NON_APPLICABLE' as 'ASSUJETTI' | 'NON_APPLICABLE', mentionTva: 'TVA non applicable' };
  protected tauxPourcent = 18;

  async ngOnInit(): Promise<void> {
    try {
      const m = await this.api.get<MentionsFacture>(URL);
      this.f = { raisonSociale: m.raisonSociale ?? '', ninea: m.ninea ?? '', rccm: m.rccm ?? '', adresseSiege: m.adresseSiege ?? '', regimeTva: m.regimeTva, mentionTva: m.mentionTva };
      this.tauxPourcent = m.tauxTvaBp / 100;
      this.manquantes.set(m.manquantes);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private corps(): unknown {
    return {
      raisonSociale: this.f.raisonSociale.trim(), ninea: this.f.ninea.trim(), rccm: this.f.rccm.trim(), adresseSiege: this.f.adresseSiege.trim(),
      regimeTva: this.f.regimeTva, tauxTvaBp: Math.round((this.tauxPourcent || 0) * 100), mentionTva: this.f.mentionTva.trim(),
    };
  }

  protected async voirApercu(): Promise<void> {
    this.erreur.set(null);
    this.apercuEnCours.set(true);
    try {
      this.apercu.set(await this.api.post<ApercuFacture>(`${URL}/apercu`, this.corps()));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.apercuEnCours.set(false);
    }
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      const m = await this.api.put<MentionsFacture>(URL, this.corps());
      this.manquantes.set(m.manquantes);
      this.info.set('Mentions enregistrées. Les prochaines factures les porteront ; les factures déjà émises ne changent pas.');
      this.rechargement.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
