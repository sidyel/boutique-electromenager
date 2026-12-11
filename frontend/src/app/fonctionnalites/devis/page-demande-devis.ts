import { HttpClient } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { catchError, of } from 'rxjs';

import { ZoneLivraison } from '../../noyau/api/modeles';
import { lireErreur } from '../../noyau/auth/erreurs-api';
import { focaliserPremiereErreur } from '../../noyau/auth/focus-erreur';
import { ConsentementService } from '../../noyau/consentement/consentement.service';
import { DevisService } from '../../noyau/devis/devis.service';
import { DemandeRecue, TYPES_PROJET, TypeProjet } from '../../noyau/devis/modeles-devis';
import { SeoService } from '../../noyau/seo/seo.service';
import { SuiviService } from '../../noyau/suivi/suivi.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { Champ } from '../../partage/composants/champ/champ';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';

const PHOTOS_MAXIMUM = 6;

/** « Demander un devis » : chambres froides, climatisation d'un local et produits vendus sur devis. */
@Component({
  selector: 'bi-page-demande-devis',
  imports: [ReactiveFormsModule, Bouton, Champ, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './page-demande-devis.html',
  styleUrl: './page-demande-devis.scss',
})
export class PageDemandeDevis {
  /** Paramètres d'adresse : produit « sur devis » d'où vient le client. */
  readonly produit = input<string>();
  readonly nomProduit = input<string>();

  private readonly devis = inject(DevisService);
  private readonly suivi = inject(SuiviService);
  private readonly consentement = inject(ConsentementService);
  private readonly hote = inject(ElementRef<HTMLElement>);
  private readonly injecteur = inject(Injector);

  protected readonly types = TYPES_PROJET;
  protected readonly zones = toSignal(
    inject(HttpClient)
      .get<ZoneLivraison[]>('/api/livraison/zones')
      .pipe(catchError(() => of<ZoneLivraison[]>([]))),
    { initialValue: [] as ZoneLivraison[] },
  );
  protected readonly visite = signal<{ prix: number; deductible: boolean } | null>(null);

  protected readonly formulaire = inject(FormBuilder).nonNullable.group({
    typeProjet: ['CHAMBRE_FROIDE' as TypeProjet],
    longueur: [''],
    largeur: [''],
    hauteur: [''],
    volume: [''],
    temperature: ['' as '' | 'POSITIVE' | 'NEGATIVE'],
    temperatureDegres: [''],
    usage: ['', Validators.maxLength(200)],
    zoneId: [0, Validators.min(1)],
    quartier: ['', Validators.maxLength(80)],
    adresse: ['', Validators.maxLength(255)],
    delaiSouhaite: [''],
    message: ['', Validators.maxLength(2000)],
    nom: ['', [Validators.required, Validators.maxLength(120)]],
    telephone: ['', Validators.required],
    email: ['', Validators.email],
    siteWeb: [''],
  });

  private readonly type = toSignal(this.formulaire.controls.typeProjet.valueChanges, { initialValue: 'CHAMBRE_FROIDE' });
  protected readonly chambreFroide = computed(() => this.type() === 'CHAMBRE_FROIDE');

  protected readonly photos = signal<File[]>([]);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  private readonly erreursServeur = signal<Record<string, string>>({});
  protected readonly recue = signal<DemandeRecue | null>(null);
  protected readonly photosEchouees = signal(0);

  constructor() {
    inject(SeoService).definirPage({
      titre: 'Demande de devis : chambre froide et climatisation',
      description:
        'Décrivez votre projet de chambre froide, de climatisation ou d’équipement professionnel : nous vous rappelons et établissons un devis détaillé, installation comprise.',
      canonique: '/demande-de-devis',
    });
    afterNextRender(() => {
      this.devis.visite().then(
        (v) => this.visite.set(v),
        () => undefined,
      );
    });
  }

  protected erreurChamp(nom: 'nom' | 'telephone' | 'email' | 'zoneId'): string | null {
    const serveur = this.erreursServeur()[nom];
    if (serveur) return serveur;
    const controle = this.formulaire.controls[nom];
    if (!controle.touched || controle.valid) return null;
    if (nom === 'zoneId') return 'Choisissez votre zone.';
    if (nom === 'email') return 'Cette adresse e-mail n’est pas valide.';
    return nom === 'nom' ? 'Indiquez votre nom.' : 'Indiquez un numéro de téléphone.';
  }

  protected choisirPhotos(evenement: Event): void {
    const champ = evenement.target as HTMLInputElement;
    this.photos.set([...this.photos(), ...Array.from(champ.files ?? [])].slice(0, PHOTOS_MAXIMUM));
    champ.value = '';
  }

  protected retirerPhoto(index: number): void {
    this.photos.update((liste) => liste.filter((_, i) => i !== index));
  }

  async envoyer(): Promise<void> {
    if (this.envoi()) return;
    this.erreursServeur.set({});
    this.erreur.set(null);
    this.formulaire.markAllAsTouched();
    if (this.formulaire.invalid) {
      focaliserPremiereErreur(this.hote.nativeElement, this.injecteur);
      return;
    }
    this.envoi.set(true);
    const f = this.formulaire.getRawValue();
    const texte = (v: string) => v.trim() || null;
    // Le client compte en mètres, le serveur en centimètres entiers
    const nombre = (v: string, facteur = 1) => {
      const n = Number(String(v).replace(',', '.'));
      return String(v).trim() && Number.isFinite(n) ? Math.round(n * facteur) : null;
    };
    const froid = f.typeProjet === 'CHAMBRE_FROIDE';
    try {
      const recue = await this.devis.demander({
        typeProjet: f.typeProjet,
        produitId: Number(this.produit()) || null,
        longueurCm: nombre(f.longueur, 100),
        largeurCm: nombre(f.largeur, 100),
        hauteurCm: nombre(f.hauteur, 100),
        volumeM3: nombre(f.volume),
        temperature: froid ? f.temperature || null : null,
        temperatureDegres: froid ? nombre(f.temperatureDegres) : null,
        usage: texte(f.usage),
        zoneId: Number(f.zoneId),
        ville: this.zones().find((z) => z.id === Number(f.zoneId))?.nom ?? null,
        quartier: texte(f.quartier),
        adresse: texte(f.adresse),
        delaiSouhaite: texte(f.delaiSouhaite),
        message: texte([this.nomProduit() ? `Produit : ${this.nomProduit()}.` : '', f.message].join(' ')),
        nom: f.nom.trim(),
        telephone: f.telephone.trim(),
        email: texte(f.email),
        consentementPublicitaire: this.consentement.publicite(),
        siteWeb: f.siteWeb,
      });
      this.suivi.demanderDevis(recue.reference);
      await this.envoyerPhotos(recue);
      this.recue.set(recue);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreursServeur.set(lue.champs);
      this.erreur.set(lue.message);
      focaliserPremiereErreur(this.hote.nativeElement, this.injecteur);
    } finally {
      this.envoi.set(false);
    }
  }

  /** Une photo qui échoue ne perd pas la demande : on le dit, le client pourra l'envoyer par WhatsApp. */
  private async envoyerPhotos(recue: DemandeRecue): Promise<void> {
    if (!recue.jetonPhotos) return;
    let echecs = 0;
    for (const photo of this.photos()) {
      try {
        await this.devis.joindrePhoto(recue, crypto.randomUUID(), photo);
      } catch {
        echecs++;
      }
    }
    this.photosEchouees.set(echecs);
  }
}
