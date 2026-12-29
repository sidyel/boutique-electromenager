import { DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';

import { FicheProduit, VarianteFiche } from '../../../noyau/api/modeles';
import { ParametresSiteService, lienWhatsApp } from '../../../noyau/donnees/parametres-site.service';
import { PanierService } from '../../../noyau/panier/panier.service';
import { SuiviService } from '../../../noyau/suivi/suivi.service';
import { Bouton } from '../../../partage/composants/bouton/bouton';
import { Icone } from '../../../partage/composants/icone/icone';
import { ICONES_CONFIANCE } from '../../../partage/composants/icone/icones-confiance';
import { Prix } from '../../../partage/composants/prix/prix';
import { PrixFcfaPipe, formaterPrixFcfa } from '../../../partage/pipes/prix-fcfa.pipe';
import { messageWhatsAppProduit, reassurance } from '../fiche';
import { ZonesLivraison } from '../zones-livraison/zones-livraison';

/**
 * Bloc d'achat de la fiche : prix TTC, disponibilité, délai de livraison, boutons, téléphone, réassurance.
 * - Ordre des boutons réglé dans les paramètres (`boutonPrincipalFiche`) : panier en principal par défaut,
 *   WhatsApp juste en dessous, bien visible (ou l'inverse).
 * - Variante en rupture : prix affiché, bouton panier désactivé, pas de délai de livraison ; WhatsApp
 *   reste proposé pour demander le retour en stock (ou un devis, si elle peut être commandée pour le client).
 * - Variante sur commande : panier possible, délai annoncé après l'acompte, rien à payer à la commande.
 * - Sur mobile, une barre d'achat collante (bas de l'écran, à portée du pouce) apparaît quand les boutons
 *   sortent de l'écran.
 */
@Component({
  selector: 'bi-bloc-achat',
  imports: [Bouton, Icone, Prix, PrixFcfaPipe, RouterLink, ZonesLivraison],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './bloc-achat.html',
  styleUrl: './bloc-achat.scss',
})
export class BlocAchat {
  private readonly site = inject(ParametresSiteService);
  private readonly panier = inject(PanierService);
  private readonly suivi = inject(SuiviService);
  private readonly document = inject(DOCUMENT);

  readonly fiche = input.required<FicheProduit>();
  readonly variante = input.required<VarianteFiche>();
  /** Nom complet affiché (marque + nom). */
  readonly nom = input.required<string>();

  private readonly actions = viewChild<ElementRef<HTMLElement>>('actions');

  protected readonly rupture = computed(() => this.variante().disponibilite === 'RUPTURE');
  /** Stock à zéro, vendue sur commande : ajout au panier possible, sans paiement avant la vérification. */
  protected readonly surCommande = computed(() => this.variante().disponibilite === 'SUR_COMMANDE');
  protected readonly afficherTtc = computed(() => this.site.parametres()?.afficherTtc === true);
  protected readonly whatsappPrincipal = computed(() => this.site.parametres()?.boutonPrincipalFiche === 'WHATSAPP');
  protected readonly delai = computed(() => (this.rupture() ? null : (this.site.parametres()?.delaiLivraison ?? null)));
  protected readonly elementsConfiance = computed(() =>
    reassurance(this.site.elementsConfiance()).map((e) => ({
      ...e,
      nomIcone: e.icone ? ICONES_CONFIANCE[e.icone] : null,
    })),
  );
  protected readonly telephone = computed(() => ({
    lien: this.site.lienTelephone(),
    affiche: this.site.telephoneAffiche(),
  }));

  protected readonly lienWhatsApp = computed(() => {
    const variante = this.variante();
    const fiche = this.fiche();
    const origine = this.document.location?.origin ?? '';
    const url = `${origine}/produit/${fiche.slug}?variante=${variante.id}`;
    const message = messageWhatsAppProduit(
      this.nom(),
      variante,
      fiche.surDevis ? '' : formaterPrixFcfa(variante.prix),
      url,
      fiche.variantes.length > 1,
    );
    return lienWhatsApp(this.site.parametres()?.whatsapp, message);
  });

  /** Refus de l'ajout (stock insuffisant, quantité maximale…), annoncé aux lecteurs d'écran. */
  protected readonly annonce = signal<string | null>(null);
  protected readonly ajoutEnCours = signal(false);
  /** Boutons principaux visibles à l'écran (sinon, barre collante sur mobile). */
  protected readonly actionsVisibles = signal(true);
  protected readonly demandesZones = signal(0);
  /**
   * Installation de la variante choisie : chaque puissance a la sienne (un 2,5 CV ne s'installe pas au prix d'un
   * 1,5 CV). Réponse d'avant la V63 (sans ce champ) : celle du produit.
   */
  protected readonly installation = computed(() => {
    const variante = this.variante();
    return variante.installation !== undefined ? variante.installation : this.fiche().installation;
  });
  /** Aucune installation en ligne pour cette puissance alors que d'autres en ont une : on oriente vers WhatsApp. */
  protected readonly installationNonProposee = computed(
    () => !this.installation() && this.fiche().variantes.some((v) => !!v.installation),
  );
  /** « Ajouter l'installation » cochée par le client ; toujours vraie si l'installation est obligatoire. */
  private readonly installationCochee = signal(false);
  protected readonly installationChoisie = computed(
    () => this.installation()?.obligatoire === true || (this.installationCochee() && !!this.installation()),
  );

  /** Installation obligatoire : la case reste cochée (sans être grisée, pour garder son contraste). */
  protected garderCochee(evenement: Event, obligatoire: boolean): void {
    if (obligatoire) evenement.preventDefault();
  }

  protected basculerInstallation(cochee: boolean): void {
    this.installationCochee.set(cochee);
  }

  constructor() {
    const destruction = inject(DestroyRef);
    afterNextRender(() => {
      if (typeof IntersectionObserver === 'undefined') return;
      const observateur = new IntersectionObserver(([entree]) => this.actionsVisibles.set(entree.isIntersecting));
      const actions = this.actions();
      if (actions) observateur.observe(actions.nativeElement);
      destruction.onDestroy(() => observateur.disconnect());
    });
  }

  /** Ajout d'un exemplaire ; le panier latéral s'ouvre (PanierService), le suivi part avec le prix du serveur. */
  protected async ajouterAuPanier(): Promise<void> {
    if (this.rupture() || this.ajoutEnCours()) return;
    this.annonce.set(null);
    this.ajoutEnCours.set(true);
    const ajoute = await this.panier.ajouter(this.variante().id, 1, this.installationChoisie());
    this.ajoutEnCours.set(false);
    if (!ajoute) {
      this.annonce.set(this.panier.erreur());
      this.panier.erreur.set(null);
    }
  }

  protected contacterWhatsApp(): void {
    this.suivi.contactWhatsApp('fiche-produit', this.variante().sku);
  }

  protected voirZones(): void {
    this.demandesZones.update((n) => n + 1);
  }
}
