import { DOCUMENT } from '@angular/common';
import { Injectable, Injector, effect, inject, signal, untracked } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';

import { DeviseSuivi, ModeLivraison, ModePaiement, ParametresPublics, ProduitResume } from '../api/modeles';
import { ChoixConsentement, ConsentementService } from '../consentement/consentement.service';
import { ParametresSiteService } from '../donnees/parametres-site.service';
import { quandInactif } from '../inactivite';
import { PlateformeService } from '../plateforme.service';
import {
  CONSENT_MODE_REFUSE,
  DEVISE,
  FORMAT_ID_GTM,
  FORMAT_ID_PIXEL_META,
  FbqFile,
  FenetreRegies,
  URL_GTM,
  URL_PIXEL_META,
  chargeMeta,
  chargerScript,
  consentModePour,
  convertirChargeMeta,
  convertirEcommerce,
  itemGa4,
  nouvelId,
  preparerDataLayer,
  preparerFbq,
} from './regies';

/** Liste de produits vue : `item_list_id` GA4 (« accueil-nouveautes », « categorie-climatiseurs »…). */
export interface ListeSuivie {
  id: string;
  nom: string;
}

/** Article d'un événement de panier ou de commande : `sku` = `item_id` GA4 = `content_ids` Meta = id des flux. */
export interface ArticleSuivi {
  sku: string;
  nom: string;
  marque: string;
  categorie: string;
  variante: string;
  prix: number;
  quantite: number;
}

export type OrigineWhatsApp =
  | 'flottant'
  | 'entete'
  | 'pied-de-page'
  | 'fiche-produit'
  | 'liste-vide'
  | 'recherche-vide';

/** Empreintes SHA-256 calculées par le serveur (jamais de donnée en clair ici), reçues seulement avec le consentement. */
export interface ConversionAmelioree {
  emailHache: string | null;
  telephoneHache: string | null;
  prenomHache: string | null;
  nomHache: string | null;
  pays: string | null;
}

/** Compléments d'un événement de commande. */
export interface OptionsCommandeSuivie {
  /** Frais de livraison en FCFA. */
  frais?: number;
  codePromo?: string | null;
  /** Conversions améliorées de Google Ads : poussées dans `user_data` seulement si le serveur les a fournies. */
  utilisateur?: ConversionAmelioree | null;
}

/**
 * Point d'entrée UNIQUE du suivi publicitaire (CLAUDE.md, « Règles de suivi publicitaire »).
 * Aucun composant n'appelle gtag ou fbq directement.
 *
 * - **Google** : événements au format e-commerce GA4 dans `dataLayer` (`currency: "XOF"`, ou euros si la devise de
 *   secours est réglée ; `item_id` = SKU de la variante). Google Tag Manager, chargé depuis l'identifiant de `ParametresSite`, les lit.
 * - **Meta** : pixel chargé par l'application (pas par GTM), `eventID` sur chaque événement ; `Purchase` partage
 *   `achat-{numero}` avec l'API Conversions du serveur (dédoublonnage).
 * - **Consentement** : pour Google, « tout refusé » est poussé dès la création du service (Consent Mode v2), puis
 *   chaque choix du visiteur ; GTM est chargé pour tous. Le pixel Meta, lui, **n'existe pas** sans consentement
 *   publicitaire : ni file `fbq`, ni script, ni contact avec Meta, et les événements de ce moment-là sont
 *   abandonnés (pas rejoués après coup). Au retrait du consentement : `fbq('consent','revoke')` et plus aucun envoi.
 * - Les scripts de GTM et du pixel ne sont chargés qu'après l'événement `load`, quand le navigateur est inactif :
 *   ils ne concurrencent pas le premier affichage.
 * - **Jamais** pendant le rendu serveur ni sur `/admin`. Aucune donnée personnelle en clair : seulement les
 *   empreintes que fournit le serveur, et seulement avec le consentement publicitaire.
 *
 * Les événements poussés avant le chargement des scripts attendent dans `dataLayer` (GTM) et, avec le
 * consentement publicitaire, dans la file de `fbq` : chacun est rejoué à l'arrivée de son script.
 */
@Injectable({ providedIn: 'root' })
export class SuiviService {
  private readonly document = inject(DOCUMENT);
  private readonly navigateur = inject(PlateformeService).estNavigateur;
  private readonly consentement = inject(ConsentementService);
  private readonly injecteur = inject(Injector);
  private readonly router = inject(Router);

  private regiesPreparees = false;
  /** Produits vus dans les listes et fiches : complètent nom, marque et catégorie des ajouts au panier. */
  private readonly connus = new Map<string, ArticleSuivi>();
  private idGtm: string | null = null;
  /** Devises des montants envoyés (réglage de l'administration). */
  private deviseGoogle: DeviseSuivi = DEVISE;
  private deviseMeta: DeviseSuivi = DEVISE;
  /** Objets `ecommerce` poussés avant la lecture de la devise : convertis avant que GTM les lise. */
  private readonly aConvertir: Record<string, unknown>[] = [];
  /** Identifiant du pixel ; null : pas lu encore ou pas configuré (voir `configure`). */
  private idPixel: string | null = null;
  private pixelInitialise = false;
  /** Événements d'un visiteur consentant en attente de la lecture de l'identifiant du pixel. */
  private readonly fileMeta: (() => void)[] = [];
  private publiciteAppliquee: boolean | undefined;
  private dernierePage: string | null = null;
  /** Dernière page dont le `PageView` a été donné à Meta. */
  private pageMeta: string | null = null;
  private readonly configure = signal(false);
  private readonly inactif = signal(false);

  constructor() {
    if (!this.navigateur) return;
    effect(() => {
      const choix = this.consentement.choix();
      untracked(() => this.appliquerConsentement(choix));
    });
    // Après le load, pendant l'inactivité : lecture des identifiants (paramètres publics, déjà dans la page) puis
    // chargement des scripts. Le service des paramètres n'est demandé qu'à ce moment-là.
    quandInactif(this.document, () => this.inactif.set(true));
    effect(() => {
      if (!this.inactif()) return;
      const parametres = this.injecteur.get(ParametresSiteService).parametres();
      if (!parametres) return;
      untracked(() => {
        if (!this.configure()) this.configurer(parametres.suivi);
        this.chargerScripts();
      });
    });
    // Une page vue à chaque navigation de l'application monopage (la première comprise)
    this.router.events.subscribe((e) => {
      if (e instanceof NavigationEnd) this.vuePage(e.urlAfterRedirects);
    });
    if (this.router.navigated) this.vuePage(this.router.url);
  }

  // ------------------------------------------------------------------ consentement

  /** Pousse le consentement dans `dataLayer` (Consent Mode v2) et active ou coupe le pixel Meta. */
  private appliquerConsentement(choix: ChoixConsentement | null): void {
    const fenetre = this.fenetre();
    if (!fenetre) return;
    preparerDataLayer(fenetre);
    if (!this.regiesPreparees) {
      // La valeur par défaut doit précéder toute autre commande ; `wait_for_update` laisse le temps de lire le choix
      fenetre.gtag?.('consent', 'default', { ...CONSENT_MODE_REFUSE, wait_for_update: 500 });
      this.regiesPreparees = true;
    }
    if (choix) fenetre.gtag?.('consent', 'update', consentModePour(choix));
    this.appliquerConsentementMeta(fenetre, choix?.publicite === true);
  }

  private appliquerConsentementMeta(fenetre: Window & FenetreRegies, accorde: boolean): void {
    const avant = this.publiciteAppliquee;
    this.publiciteAppliquee = accorde;
    if (!accorde) {
      this.fileMeta.length = 0;
      if (this.pixelInitialise) fenetre.fbq?.('consent', 'revoke');
      return;
    }
    if (this.pixelInitialise) fenetre.fbq?.('consent', 'grant');
    else if (this.idPixel) this.initialiserPixel(fenetre);
    // Accord donné pendant la visite : Meta n'a encore rien reçu de la page affichée
    if (avant === false && this.dernierePage && this.pageMeta !== this.dernierePage) this.pageVueMeta(this.dernierePage);
    if (this.inactif()) this.chargerScripts();
  }

  /** `init` doit précéder tout `track` : les événements qui attendaient partent ensuite, dans l'ordre. */
  private initialiserPixel(fenetre: Window & FenetreRegies): void {
    if (this.pixelInitialise || !this.idPixel) return;
    preparerFbq(fenetre)('init', this.idPixel);
    this.pixelInitialise = true;
    this.fileMeta.splice(0).forEach((tache) => tache());
  }

  // ------------------------------------------------------------------ configuration et chargement

  private configurer(reglages: ParametresPublics['suivi']): void {
    this.configure.set(true);
    this.deviseGoogle = reglages?.deviseGoogle ?? DEVISE;
    this.deviseMeta = reglages?.deviseMeta ?? DEVISE;
    this.aConvertir.splice(0).forEach((e) => convertirEcommerce(e, this.deviseGoogle));
    const fenetre = this.fenetre();
    if (!fenetre) return;
    const idGtm = reglages?.idGoogleTagManager;
    const idPixel = reglages?.idPixelMeta;
    if (idGtm && FORMAT_ID_GTM.test(idGtm)) {
      this.idGtm = idGtm;
      // Démarrage de GTM, comme dans l'extrait officiel : poussé avant le chargement du script
      preparerDataLayer(fenetre).push({ 'gtm.start': Date.now(), event: 'gtm.js' });
    }
    if (idPixel && FORMAT_ID_PIXEL_META.test(idPixel)) {
      this.idPixel = idPixel;
      if (this.consentement.publicite()) this.initialiserPixel(fenetre);
    } else {
      this.fileMeta.length = 0;
    }
  }

  private chargerScripts(): void {
    if (this.idGtm) chargerScript(this.document, `${URL_GTM}?id=${this.idGtm}`);
    if (this.pixelInitialise && this.consentement.publicite()) chargerScript(this.document, URL_PIXEL_META);
  }

  // ------------------------------------------------------------------ outils

  private fenetre(): (Window & FenetreRegies) | null {
    if (!this.navigateur) return null;
    // Rien n'est suivi dans l'administration, même si le visiteur y arrive depuis une page publique
    if (this.document.location?.pathname.startsWith('/admin')) return null;
    return this.document.defaultView as (Window & FenetreRegies) | null;
  }

  /** Pousse un événement dans `dataLayer` ; `ecommerce` est vidé d'abord (recommandation GA4). */
  private pousser(evenement: string, donnees: Record<string, unknown> = {}, idEvenement = nouvelId()): void {
    const fenetre = this.fenetre();
    if (!fenetre) return;
    const dataLayer = preparerDataLayer(fenetre);
    if ('ecommerce' in donnees) {
      dataLayer.push({ ecommerce: null });
      const ecommerce = donnees['ecommerce'] as Record<string, unknown>;
      if (this.configure()) convertirEcommerce(ecommerce, this.deviseGoogle);
      else this.aConvertir.push(ecommerce);
    }
    dataLayer.push({ event: evenement, event_id: idEvenement, ...donnees });
  }

  /**
   * Événement du pixel Meta avec `eventID`. Abandonné sans consentement publicitaire ; mis en attente tant que
   * l'identifiant du pixel n'est pas lu.
   */
  private meta(evenement: string, donnees: Record<string, unknown>, idEvenement = nouvelId()): void {
    const fenetre = this.fenetre();
    if (!fenetre || !this.consentement.publicite() || (this.configure() && !this.idPixel)) return;
    // La devise est lue au moment de l'envoi : un événement en attente part dans la bonne devise
    const envoyer = (): void =>
      (fenetre.fbq as FbqFile)('track', evenement, convertirChargeMeta(donnees, this.deviseMeta), { eventID: idEvenement });
    if (this.configure()) {
      this.initialiserPixel(fenetre);
      envoyer();
    } else if (this.fileMeta.length < 50) this.fileMeta.push(envoyer);
  }

  private pageVueMeta(url: string, idEvenement = nouvelId()): void {
    if (!this.consentement.publicite()) return;
    this.pageMeta = url;
    this.meta('PageView', {}, idEvenement);
  }

  private vuePage(url: string): void {
    if (url === this.dernierePage || url.startsWith('/admin')) return;
    this.dernierePage = url;
    // Un court délai : le titre de la page est posé par la page elle-même, après la navigation
    setTimeout(() => {
      const idEvenement = nouvelId();
      this.pousser(
        'page_view',
        {
          page_location: new URL(url, this.document.location.origin).href,
          page_path: url.split('?')[0],
          page_title: this.document.title,
        },
        idEvenement,
      );
      if (this.pageMeta !== url) this.pageVueMeta(url, idEvenement);
    }, 300);
  }

  private static article(produit: ProduitResume): ArticleSuivi {
    return {
      sku: produit.skuParDefaut,
      nom: produit.nom,
      marque: produit.marque.nom,
      categorie: produit.categorie.nom,
      variante: '',
      prix: produit.prix,
      quantite: 1,
    };
  }

  private retenir(produit: ProduitResume): ArticleSuivi {
    const article = SuiviService.article(produit);
    this.connus.set(article.sku, article);
    return article;
  }

  // ------------------------------------------------------------------ catalogue

  /** Fiche produit affichée (view_item / ViewContent). */
  voirProduit(produit: ProduitResume): void {
    this.voirArticle(this.retenir(produit));
  }

  /** Article consulté décrit directement (pack : sa propre référence). */
  voirArticle(article: ArticleSuivi): void {
    this.connus.set(article.sku, article);
    const idEvenement = nouvelId();
    this.pousser(
      'view_item',
      { ecommerce: { currency: DEVISE, value: article.prix, items: [itemGa4(article)] } },
      idEvenement,
    );
    this.meta(
      'ViewContent',
      { ...chargeMeta([article], article.prix), content_name: article.nom, content_category: article.categorie },
      idEvenement,
    );
  }

  /** Liste de produits affichée (view_item_list). */
  voirListe(liste: ListeSuivie, produits: readonly ProduitResume[]): void {
    const items = produits.map((p, index) =>
      itemGa4(this.retenir(p), { index, item_list_id: liste.id, item_list_name: liste.nom }),
    );
    this.pousser('view_item_list', { ecommerce: { item_list_id: liste.id, item_list_name: liste.nom, items } });
  }

  /** Clic sur une carte produit dans une liste (select_item). */
  choisirProduit(liste: ListeSuivie, produit: ProduitResume, position: number): void {
    const article = this.retenir(produit);
    this.pousser('select_item', {
      ecommerce: {
        item_list_id: liste.id,
        item_list_name: liste.nom,
        items: [itemGa4(article, { index: position, item_list_id: liste.id, item_list_name: liste.nom })],
      },
    });
  }

  /** Recherche validée (search / Search). */
  rechercher(terme: string): void {
    const idEvenement = nouvelId();
    this.pousser('search', { search_term: terme }, idEvenement);
    this.meta('Search', { search_string: terme }, idEvenement);
  }

  // ------------------------------------------------------------------ panier

  /** Ajout au panier (add_to_cart / AddToCart). */
  ajouterAuPanier(sku: string, prix: number, quantite: number, details?: Partial<ArticleSuivi>): void {
    const connu = this.connus.get(sku);
    const article: ArticleSuivi = {
      ...(connu ?? { sku, nom: '', marque: '', categorie: '', variante: '' }),
      ...details,
      prix,
      quantite,
    };
    const idEvenement = nouvelId();
    this.pousser(
      'add_to_cart',
      { ecommerce: { currency: DEVISE, value: prix * quantite, items: [itemGa4(article)] } },
      idEvenement,
    );
    this.meta('AddToCart', { ...chargeMeta([article], prix * quantite), content_name: article.nom || undefined }, idEvenement);
  }

  /** Retrait du panier, ou quantité réduite (remove_from_cart) : `article.quantite` = quantité retirée. */
  retirerDuPanier(article: ArticleSuivi): void {
    this.pousser('remove_from_cart', {
      ecommerce: { currency: DEVISE, value: article.prix * article.quantite, items: [itemGa4(article)] },
    });
  }

  /**
   * Panier affiché (view_cart) : page panier ou ouverture du tiroir. Lignes commandables seulement, aux prix
   * recalculés par le serveur ; `valeur` = sous-total moins la remise (hors livraison).
   */
  voirPanier(lignes: readonly ArticleSuivi[], valeur: number): void {
    this.pousser('view_cart', { ecommerce: { currency: DEVISE, value: valeur, items: lignes.map((l) => itemGa4(l)) } });
  }

  /** Ajout à la liste de souhaits (add_to_wishlist / AddToWishlist). Pas encore d'écran qui l'appelle. */
  ajouterAuxSouhaits(sku: string, prix: number): void {
    const article: ArticleSuivi = { ...(this.connus.get(sku) ?? { sku, nom: '', marque: '', categorie: '', variante: '' }), prix, quantite: 1 };
    const idEvenement = nouvelId();
    this.pousser('add_to_wishlist', { ecommerce: { currency: DEVISE, value: prix, items: [itemGa4(article)] } }, idEvenement);
    this.meta('AddToWishlist', chargeMeta([article], prix), idEvenement);
  }

  // ------------------------------------------------------------------ tunnel de commande

  /** Tunnel de commande ouvert (begin_checkout / InitiateCheckout). Une fois par visite du tunnel. */
  commencerCommande(lignes: readonly ArticleSuivi[], valeur: number): void {
    const idEvenement = nouvelId();
    this.pousser(
      'begin_checkout',
      { ecommerce: { currency: DEVISE, value: valeur, items: lignes.map((l) => itemGa4(l)) } },
      idEvenement,
    );
    this.meta('InitiateCheckout', chargeMeta(lignes, valeur), idEvenement);
  }

  /** Mode de livraison validé (add_shipping_info) ; `frais` en FCFA, 0 si offerts ou retrait. */
  choisirLivraison(lignes: readonly ArticleSuivi[], valeur: number, mode: ModeLivraison, frais: number): void {
    this.pousser('add_shipping_info', {
      ecommerce: {
        currency: DEVISE,
        value: valeur,
        shipping_tier: mode,
        shipping: frais,
        items: lignes.map((l) => itemGa4(l)),
      },
    });
  }

  /** Mode de paiement validé (add_payment_info / AddPaymentInfo). */
  choisirPaiement(lignes: readonly ArticleSuivi[], valeur: number, mode: ModePaiement): void {
    const idEvenement = nouvelId();
    this.pousser(
      'add_payment_info',
      { ecommerce: { currency: DEVISE, value: valeur, payment_type: mode, items: lignes.map((l) => itemGa4(l)) } },
      idEvenement,
    );
    this.meta('AddPaymentInfo', chargeMeta(lignes, valeur), idEvenement);
  }

  /**
   * Achat (purchase / Purchase) : appelé une seule fois par commande (contrôle du serveur), quand la vente est
   * acquise (paiement en ligne confirmé), jamais sur la seule foi du retour du navigateur. `idEvenement`
   * (« achat-CMD-… ») est partagé avec l'API Conversions de Meta pour le dédoublonnage ; `transaction_id` est le
   * numéro de commande. `valeur` = total payé, livraison comprise (`shipping` la détaille).
   */
  achat(
    numero: string,
    lignes: readonly ArticleSuivi[],
    valeur: number,
    idEvenement: string,
    options: OptionsCommandeSuivie = {},
  ): void {
    this.pousser(
      'purchase',
      {
        ecommerce: {
          transaction_id: numero,
          currency: DEVISE,
          value: valeur,
          shipping: options.frais ?? 0,
          coupon: options.codePromo || undefined,
          items: lignes.map((l) => itemGa4(l)),
        },
        ...SuiviService.donneesUtilisateur(options.utilisateur),
      },
      idEvenement,
    );
    this.meta('Purchase', chargeMeta(lignes, valeur), idEvenement);
  }

  /**
   * Commande à la livraison passée (événement personnalisé `commande_livraison`) : PAS un achat. Une commande à
   * la livraison peut être refusée à la porte ; le vrai `Purchase` part du serveur à la livraison (ADR 0008 §10).
   */
  commandeLivraison(
    numero: string,
    lignes: readonly ArticleSuivi[],
    valeur: number,
    options: OptionsCommandeSuivie = {},
  ): void {
    this.pousser(
      'commande_livraison',
      {
        ecommerce: {
          transaction_id: numero,
          currency: DEVISE,
          value: valeur,
          shipping: options.frais ?? 0,
          coupon: options.codePromo || undefined,
          items: lignes.map((l) => itemGa4(l)),
        },
      },
      `commande-livraison-${numero}`,
    );
  }

  /** `user_data` des conversions améliorées de Google : empreintes seulement, noms de clés de Google. */
  private static donneesUtilisateur(u: ConversionAmelioree | null | undefined): Record<string, unknown> {
    if (!u) return {};
    const adresse: Record<string, unknown> = {};
    if (u.prenomHache) adresse['sha256_first_name'] = u.prenomHache;
    if (u.nomHache) adresse['sha256_last_name'] = u.nomHache;
    if (u.pays) adresse['country'] = u.pays;
    const donnees: Record<string, unknown> = {};
    if (u.emailHache) donnees['sha256_email_address'] = u.emailHache;
    if (u.telephoneHache) donnees['sha256_phone_number'] = u.telephoneHache;
    if (Object.keys(adresse).length) donnees['address'] = adresse;
    return Object.keys(donnees).length ? { user_data: donnees } : {};
  }

  // ------------------------------------------------------------------ compte, promotions, contact

  /** Inscription réussie (sign_up / CompleteRegistration). */
  inscrire(): void {
    const idEvenement = nouvelId();
    this.pousser('sign_up', { method: 'email' }, idEvenement);
    this.meta('CompleteRegistration', { status: true }, idEvenement);
  }

  /** Demande de devis envoyée : une prise de contact commerciale (generate_lead / Lead), pas un achat. */
  demanderDevis(reference: string): void {
    const idEvenement = `devis-${reference}`;
    this.pousser('generate_lead', { lead_source: 'devis' }, idEvenement);
    this.meta('Lead', { content_category: 'devis' }, idEvenement);
  }

  /** Bannière promotionnelle vue ou cliquée (view_promotion / select_promotion). */
  voirPromotion(idBanniere: number, titre: string | null): void {
    this.pousser('view_promotion', { ecommerce: SuiviService.promotion(idBanniere, titre) });
  }

  choisirPromotion(idBanniere: number, titre: string | null): void {
    this.pousser('select_promotion', { ecommerce: SuiviService.promotion(idBanniere, titre) });
  }

  private static promotion(idBanniere: number, titre: string | null): Record<string, unknown> {
    return { promotion_id: String(idBanniere), promotion_name: titre ?? `banniere-${idBanniere}`, items: [] };
  }

  /**
   * Ouverture de WhatsApp (contact / Contact) : bouton flottant, en-tête, fiche produit, et demande
   * d'un produit introuvable (liste vide, recherche sans résultat).
   */
  contactWhatsApp(origine: OrigineWhatsApp, sku?: string): void {
    const idEvenement = nouvelId();
    this.pousser('contact', { contact_method: 'whatsapp', contact_origin: origine, item_id: sku }, idEvenement);
    this.meta('Contact', { content_ids: sku ? [sku] : undefined, contact_method: 'whatsapp' }, idEvenement);
  }

  /** Appel téléphonique depuis le site (contact). */
  contactTelephone(origine: 'entete' | 'pied-de-page'): void {
    const idEvenement = nouvelId();
    this.pousser('contact', { contact_method: 'telephone', contact_origin: origine }, idEvenement);
    this.meta('Contact', { contact_method: 'telephone' }, idEvenement);
  }
}
