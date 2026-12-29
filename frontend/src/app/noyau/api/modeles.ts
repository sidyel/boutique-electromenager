/**
 * Types des réponses de l'API publique (miroir des DTO du backend).
 * Montants : entiers en FCFA.
 */

/** Devise des montants envoyés aux régies publicitaires : XOF, ou EUR en secours. */
export type DeviseSuivi = 'XOF' | 'EUR';

export interface Lien {
  nom: string;
  slug: string;
}

export interface Image {
  url: string;
  texteAlternatif: string | null;
}

export type EtatProduit = 'NEUF' | 'RECONDITIONNE' | 'OCCASION';
/** `SUR_COMMANDE` : stock à zéro, vendu sur commande (acompte après vérification chez le fournisseur). */
export type Disponibilite = 'EN_STOCK' | 'STOCK_FAIBLE' | 'SUR_COMMANDE' | 'RUPTURE';

export interface CaracteristiqueCarte {
  libelle: string;
  valeur: string;
}

/** Carte produit : prix, disponibilité et SKU de la variante retenue par l'API. */
export interface ProduitResume {
  /** Vendu sur devis : ni prix ni panier. */
  surDevis?: boolean;
  id: number;
  slug: string;
  nom: string;
  marque: Lien;
  categorie: Lien;
  image: Image | null;
  varianteId: number;
  /** = item_id des événements de suivi et id des flux produits. */
  skuParDefaut: string;
  prix: number;
  prixBarre: number | null;
  reduction: number | null;
  etat: EtatProduit;
  disponibilite: Disponibilite;
  noteMoyenne: number | null;
  nombreAvis: number;
  nombreVariantes: number;
  caracteristiquesCles: CaracteristiqueCarte[] | null;
}

export type CodeSectionAccueil = 'nouveautes' | 'meilleures-ventes' | 'selection' | 'promotions';

export interface SectionAccueil {
  code: CodeSectionAccueil;
  /** Choisi par le serveur selon les données : ne jamais le remplacer côté client. */
  titre: string;
  produits: ProduitResume[];
}

export interface Accueil {
  sections: SectionAccueil[];
}

export interface CategorieNoeud {
  nom: string;
  slug: string;
  imageUrl: string | null;
  nombreProduits: number;
  enfants: CategorieNoeud[];
}

export interface MarqueResume {
  nom: string;
  slug: string;
  logoUrl: string | null;
  nombreProduits: number;
}

export type EmplacementBanniere =
  | 'ACCUEIL_CARROUSEL'
  | 'ACCUEIL_PROMO'
  | 'ENTETE_CATEGORIE'
  | 'TUNNEL_CONFIANCE'
  | 'PIED_DE_PAGE';

export interface Banniere {
  id: number;
  titre: string | null;
  sousTitre: string | null;
  texteBouton: string | null;
  lien: string | null;
  imageOrdinateurUrl: string;
  imageMobileUrl: string | null;
  texteAlternatif: string | null;
  /** Fin de l'opération (ISO 8601) : seule source d'un compte à rebours. */
  dateFin: string | null;
}

export type IconeConfiance = 'LIVRAISON' | 'GARANTIE' | 'PAIEMENT' | 'SAV' | 'RETOUR' | 'BOUTIQUE';

export interface ElementConfiance {
  icone: IconeConfiance | null;
  titre: string;
  texte: string | null;
}

export interface ParametresPublics {
  nomSite: string;
  logoUrl: string | null;
  logoSombreUrl: string | null;
  faviconUrl: string | null;
  favicons: {
    taille32: string;
    appleTouch180: string;
    manifeste192: string;
    manifeste512: string;
  } | null;
  imagePartageUrl: string | null;
  telephone: string | null;
  whatsapp: string | null;
  email: string | null;
  adresse: string | null;
  horaires: string | null;
  liensReseauxSociaux: Record<string, string>;
  messageBarreSuperieure: string | null;
  elementsConfiance: ElementConfiance[];
  verification: { google: string | null; meta: string | null };
  /** Identifiants de suivi saisis dans l'administration ; absents ou null : aucun script de régie n'est chargé. */
  suivi?: {
    idGoogleTagManager: string | null;
    idPixelMeta: string | null;
    /** Devise des montants envoyés à Meta et à Google ; absente (ancien cache) : XOF. */
    deviseMeta?: DeviseSuivi | null;
    deviseGoogle?: DeviseSuivi | null;
  } | null;
  /** Bouton d'achat mis en avant sur la fiche produit ; absent (ancien cache) : PANIER. */
  boutonPrincipalFiche?: BoutonPrincipalFiche | null;
  /** « Livré à Dakar en 24 h, en régions en 2 à 4 jours » ; null : rien n'est affiché. */
  delaiLivraison?: string | null;
  /** Politique de retour (JSON-LD MerchantReturnPolicy). */
  politiqueRetour?: PolitiqueRetour | null;
  /** Adresse structurée ; null tant que rue, ville et région ne sont pas toutes saisies. */
  adresseStructuree?: AdresseStructuree | null;
  /** Boutique ouverte au public (JSON-LD Store) ; null : pas de boutique physique. */
  boutiquePhysique?: BoutiquePhysique | null;
  /**
   * Vrai seulement si le vendeur est assujetti à la TVA : alors les prix sont annoncés « TTC ». Sinon (régime par
   * défaut « TVA non applicable »), la mention n'est pas affichée. Absent (ancien cache) : faux.
   */
  afficherTtc?: boolean;
  /**
   * Moyens de paiement réellement proposés : le site n'annonce que ceux-là. Absent (ancien cache) : seulement le
   * paiement à la livraison.
   */
  modesPaiement?: ModesPaiementActifs;
  /** Adresse publique et autorisation d'indexer (configuration du serveur : URL_SITE, INDEXATION_AUTORISEE). */
  site?: { url: string; indexationAutorisee: boolean } | null;
}

export interface ModesPaiementActifs {
  mobileMoney: boolean;
  carte: boolean;
  livraison: boolean;
}

export interface PolitiqueRetour {
  acceptes: boolean;
  /** Null si les retours sont refusés. */
  delaiJours: number | null;
  frais: 'GRATUIT' | 'A_LA_CHARGE_DU_CLIENT';
  enBoutique: boolean;
  parLivreur: boolean;
}

export interface AdresseStructuree {
  rue: string;
  ville: string;
  region: string;
  codePostal: string | null;
}

export type JourSemaine = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

export interface BoutiquePhysique {
  latitude: number | null;
  longitude: number | null;
  horaires: { jours: JourSemaine[]; ouverture: string; fermeture: string }[];
}

export type BoutonPrincipalFiche = 'PANIER' | 'WHATSAPP';

export type TypeMedia = 'IMAGE' | 'VIDEO_FICHIER' | 'VIDEO_YOUTUBE';

/** Valeur propre à une variante (puissance, capacité…), qui remplace celle du tableau de caractéristiques. */
export interface ValeurVariante {
  cle: string;
  valeur: string;
  unite: string | null;
}

export interface VarianteFiche {
  id: number;
  /** = item_id des événements de suivi et id des flux produits. */
  sku: string;
  libelle: string;
  /** Axes de choix : `{ puissance: '1,5 CV', couleur: 'Blanc' }`. */
  attributs: Record<string, string>;
  prix: number;
  prixBarre: number | null;
  reduction: number | null;
  disponibilite: Disponibilite;
  poidsGrammes: number | null;
  caracteristiques: ValeurVariante[];
  /** Codes à publier : ceux de la variante, sinon ceux du produit (repli fait par le serveur). */
  gtin: string | null;
  mpn: string | null;
  /**
   * Installation proposée pour cette variante (sa puissance), ou null si aucune n'est proposée en ligne. Absente
   * d'une réponse d'avant la V63 : celle du produit s'applique alors.
   */
  installation?: InstallationProduit | null;
  /** Vendue sur commande au-delà du stock : délai de livraison après l'acompte, en jours (null sinon). */
  delaiSurCommandeJours?: number | null;
  /** Cochée sur commande mais aucun moyen d'encaisser l'acompte : « Demander un devis » au lieu du panier. */
  surCommandeSurDevis?: boolean;
}

export interface MediaFiche {
  id: number;
  type: TypeMedia;
  url: string;
  urlMiniature: string | null;
  texteAlternatif: string | null;
  principal: boolean;
  /** Photo propre à une variante (une couleur) ; null : commune à toutes. */
  varianteId: number | null;
  idYoutube: string | null;
}

export interface CaracteristiqueFiche {
  cle: string;
  libelle: string;
  /** Mise en forme française (« 15,6 », « Oui ») ; l'unité est à part. */
  valeur: string;
  unite: string | null;
  /** Valeur propre aux variantes : remplacée par celle de la variante choisie. */
  parVariante: boolean;
}

export interface GroupeCaracteristiques {
  groupe: string;
  elements: CaracteristiqueFiche[];
}

/** Fiche produit complète (`/api/produits/{slug}`). */
export interface FicheProduit {
  surDevis?: boolean;
  id: number;
  slug: string;
  nom: string;
  descriptionCourte: string | null;
  /** HTML nettoyé par le backend (liste blanche), nettoyé à nouveau par Angular à l'affichage. */
  descriptionLongue: string | null;
  etat: EtatProduit;
  garantieMois: number;
  gtin: string | null;
  mpn: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  marque: { nom: string; slug: string; logoUrl: string | null };
  categorie: Lien;
  /** Catégories de la racine à celle du produit (incluse). */
  filAriane: Lien[];
  prixMinimum: number;
  disponibilite: Disponibilite;
  noteMoyenne: number | null;
  nombreAvis: number;
  /** Variantes actives, de la moins chère à la plus chère. */
  variantes: VarianteFiche[];
  medias: MediaFiche[];
  caracteristiques: GroupeCaracteristiques[];
  /**
   * Installation du produit (celle des variantes sans réglage propre) ; null si aucune. La fiche affiche celle de la
   * variante choisie (`VarianteFiche.installation`).
   */
  installation: InstallationProduit | null;
}

/** Case « Ajouter l'installation (+ prix) » de la fiche produit. */
export interface InstallationProduit {
  prestationId: number;
  nom: string;
  description: string | null;
  /** Ce qui est inclus : « 3 m de liaison, support mural, mise en service ». */
  inclus: string;
  prix: number;
  /** Garantie d'installation en mois, distincte de celle du fabricant. */
  garantieMois: number;
  dureeCreneaux: number;
  /** Cochée d'office, impossible à retirer. */
  obligatoire: boolean;
}

/** Avis publié : aucune donnée personnelle (« Awa D. », « Client vérifié », « Client »). */
export interface Avis {
  id: number;
  auteur: string;
  achatVerifie: boolean;
  note: number;
  titre: string | null;
  commentaire: string | null;
  date: string;
  reponseBoutique: string | null;
  dateReponse: string | null;
}

export interface ZoneLivraison {
  id: number;
  nom: string;
  villesQuartiers: string[];
  /** Frais en FCFA. */
  tarif: number;
  delaiJours: number;
  /** L'installation par nos techniciens est proposée dans cette zone. */
  installationDisponible: boolean;
  delaiInstallationJours: number;
  /** Supplément de déplacement du technicien, une fois par visite. */
  supplementDeplacement: number;
}

/** Page de résultats (`PageReponse` du backend) ; `page` commence à 1. */
export interface Page<T> {
  elements: T[];
  page: number;
  taille: number;
  totalElements: number;
  totalPages: number;
}

export interface OptionFiltre {
  valeur: string;
  libelle: string;
  nombre: number;
  selectionne: boolean;
}

export type TypeCaracteristique = 'NOMBRE' | 'TEXTE' | 'LISTE' | 'BOOLEEN';

export interface CaracteristiqueFiltre {
  cle: string;
  libelle: string;
  unite: string | null;
  type: TypeCaracteristique;
  groupe: string | null;
  valeurs: OptionFiltre[];
}

/** Facettes d'une catégorie ou d'une marque : chaque famille est comptée sans son propre filtre. */
export interface Filtres {
  totalProduits: number;
  /** Plage de prix des variantes qui conviennent, sans le filtre de prix. `null` si aucune. */
  prix: { min: number; max: number } | null;
  /** Catégorie : sous-catégories (liens). Marque : catégories proposées comme filtre. */
  sousCategories: OptionFiltre[];
  marques: OptionFiltre[];
  etats: OptionFiltre[];
  /** `null` : non compté (page de recherche), le filtre n'est pas proposé. */
  disponible: { enStock: number; selectionne: boolean } | null;
  caracteristiques: CaracteristiqueFiltre[];
}

export interface Categorie {
  nom: string;
  slug: string;
  description: string | null;
  imageUrl: string | null;
  banniereUrl: string | null;
  texteSeo: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  nombreProduits: number;
  /** Ancêtres, de la racine au parent (la catégorie elle-même n'y est pas). */
  filAriane: Lien[];
  enfants: CategorieNoeud[];
}

export interface Marque {
  nom: string;
  slug: string;
  logoUrl: string | null;
  description: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  nombreProduits: number;
}

export interface ResultatRecherche extends Page<ProduitResume> {
  requete: string;
  /** Aucun résultat exact : résultats par orthographe approchée. */
  approximatif: boolean;
  categories: OptionFiltre[];
  marques: OptionFiltre[];
  /** Rien trouvé : rayons et produits recommandés. */
  suggestions: { categories: Lien[]; produits: ProduitResume[] } | null;
}

export interface Suggestions {
  produits: ProduitResume[];
  categories: Lien[];
  marques: Lien[];
}

/** Ligne du panier (`LignePanierReponse`) : prix actuels, recalculés par le serveur. */
export interface LignePanier {
  id: number;
  varianteId: number;
  /** SKU de la variante : identifiant des événements de suivi et des flux. */
  sku: string;
  nomProduit: string;
  slugProduit: string;
  marque: string;
  categorie: string;
  libelleVariante: string;
  image: Image | null;
  prixUnitaire: number;
  /** Prix vu par le client s'il a changé depuis (« passé de X à Y »), sinon null. */
  prixPrecedent: number | null;
  quantite: number;
  /** Quantité commandable (0 si indisponible) ; le stock exact n'est jamais transmis. */
  quantiteMax: number;
  disponibilite: Disponibilite;
  totalLigne: number;
  probleme: 'INDISPONIBLE' | 'QUANTITE_TROP_ELEVEE' | null;
  /** Installation proposée avec ce produit (null si aucune) ; sa quantité suit celle du produit. */
  installation: InstallationLigne | null;
  /** L'installation choisie n'est plus proposée pour cette variante : le client doit en prendre acte avant de commander. */
  installationRetiree?: boolean;
  /** La quantité dépasse le stock d'une variante vendue sur commande : toute la ligne est sur commande. */
  surCommande?: boolean;
  delaiSurCommandeJours?: number | null;
}

export interface InstallationLigne {
  prestationId: number;
  nom: string;
  inclus: string;
  garantieMois: number;
  prixUnitaire: number;
  total: number;
  choisie: boolean;
  obligatoire: boolean;
  /** Le prix de l'installation a changé depuis l'ajout : le client doit l'accepter avant de commander. */
  prixModifie?: boolean;
  /** Prix vu par le client à l'ajout, si `prixModifie`. */
  prixUnitairePrecedent?: number | null;
}

export interface CodePromoPanier {
  code: string;
  valide: boolean;
  erreur: string | null;
  /** Avantage (« -10 % ») ou raison du refus (« À partir de 50 000 FCFA d'achat »). */
  message: string;
}

/** Un pack dans le panier (`LignePackReponse`) : un seul article, de composition non modifiable. */
export interface LignePack {
  id: number;
  packId: number;
  sku: string;
  nom: string;
  slug: string;
  image: Image | null;
  prixUnitaire: number;
  prixPrecedent: number | null;
  quantite: number;
  quantiteMax: number;
  totalLigne: number;
  /** « Vous économisez X F » pour un pack ; absent si les éléments séparés ne coûtent pas plus. */
  economie: number | null;
  avecInstallation: boolean;
  composition: string[];
  probleme: 'INDISPONIBLE' | 'QUANTITE_TROP_ELEVEE' | null;
}

/** Pack dans une liste (`/api/packs`). */
export interface PackResume {
  id: number;
  slug: string;
  sku: string;
  nom: string;
  descriptionCourte: string | null;
  image: Image | null;
  prix: number;
  economie: number | null;
  disponible: boolean;
  avecInstallation: boolean;
  composition: string[];
}

export interface ElementDePack {
  nom: string;
  libelle: string | null;
  quantite: number;
  slugProduit: string | null;
  image: Image | null;
  prestation: boolean;
  /** Ce que comprend l'installation. */
  inclus: string | null;
}

/** Fiche d'un pack (`/api/packs/{slug}`). */
export interface PackFiche {
  id: number;
  slug: string;
  sku: string;
  nom: string;
  descriptionCourte: string | null;
  description: string | null;
  images: Image[];
  prix: number;
  economie: number | null;
  /** Total des éléments achetés séparément ; absent sans économie. */
  prixSepare: number | null;
  disponible: boolean;
  quantiteMax: number;
  avecInstallation: boolean;
  dureeCreneaux: number;
  composition: ElementDePack[];
  metaTitre: string | null;
  metaDescription: string | null;
  dateFin: string | null;
}

/** Panier complet (`PanierReponse`), renvoyé par chaque route de `/api/panier`. */
export interface Panier {
  lignes: LignePanier[];
  packs: LignePack[];
  nombreArticles: number;
  sousTotal: number;
  codePromo: CodePromoPanier | null;
  remise: number;
  /** Frais de la zone choisie ; null tant qu'aucune zone n'est choisie. */
  fraisLivraison: number | null;
  livraisonOfferte: boolean;
  /** Total des installations choisies (jamais remisé par un code promo). */
  installation: number;
  /** Supplément de déplacement du technicien, une fois par visite ; null sans zone ou sans installation. */
  deplacement: number | null;
  /** Une installation est choisie mais la zone demandée ne la propose pas. */
  installationIndisponible: boolean;
  total: number;
  /** Au moins un prix a changé depuis que le client l'a vu : à accepter avant de commander. */
  prixModifies: boolean;
  commandable: boolean;
  /** Messages de la dernière action (quantité ramenée au stock, panier fusionné…). */
  avertissements: string[];
  /** Au moins une ligne sur commande : rien à payer maintenant, acompte demandé après vérification. */
  surCommande?: boolean;
  /** Le plus long délai des lignes sur commande : tout est livré en une fois. */
  delaiSurCommandeJours?: number | null;
}

/** Ce que le tunnel de commande peut proposer (`/api/commandes/options`). */
export interface OptionsCommande {
  paiementEnLigne: boolean;
  paiementLivraison: boolean;
  /** Montant maximal (FCFA) d'une commande payée à la livraison. */
  paiementLivraisonMax: number;
  retraitMagasin: boolean;
  boutiqueAdresse: string | null;
  delaiPaiementMinutes: number;
  /** Vente sur commande ouverte : acompte et délais annoncés dans le tunnel (null ou absent sinon). */
  surCommande?: { acomptePourcent: number; delaiVerificationHeures: number; delaiAcompteHeures: number } | null;
}

export type ModeLivraison = 'DOMICILE' | 'RETRAIT_MAGASIN';
/** `SUR_DEVIS` n'est jamais choisi dans le tunnel : la commande naît de l'acceptation d'un devis. */
export type ModePaiement =
  | 'MOBILE_MONEY'
  | 'CARTE_BANCAIRE'
  | 'A_LA_LIVRAISON'
  | 'SUR_DEVIS'
  | 'ACOMPTE_SOLDE'
  | 'ECHELONNE';

export type StatutCommande =
  | 'EN_ATTENTE_PAIEMENT'
  | 'EN_ATTENTE_CONFIRMATION'
  | 'CONFIRMEE'
  | 'PAYEE'
  | 'EN_PREPARATION'
  | 'EXPEDIEE'
  | 'LIVREE'
  | 'ANNULEE'
  | 'REMBOURSEE';

/** Corps de `POST /api/commandes` : jamais de prix, le serveur relit le panier. */
export interface CreationCommande {
  nomComplet: string;
  telephone: string;
  email: string | null;
  modeLivraison: ModeLivraison;
  zoneId: number | null;
  ville: string | null;
  quartier: string | null;
  adresse: string | null;
  pointDeRepere: string | null;
  telephoneLivraison: string | null;
  modePaiement: ModePaiement;
  /** Total affiché au client : refusé (409) s'il a changé entre-temps. */
  totalAttendu: number;
  attribution: AttributionCommande | null;
  /** Créneau d'installation choisi dans le tunnel ; absent = « je choisirai plus tard ». */
  rendezVous?: { date: string; creneau: 'MATIN' | 'APRES_MIDI' } | null;
  /** Paiement échelonné : nombre de versements (2 à 4). */
  nombreEcheances?: number | null;
  /** Commande sur commande : tout payer après vérification au lieu de l'acompte. */
  paiementComplet?: boolean | null;
}

export interface AttributionCommande {
  utmSource: string | null;
  utmMedium: string | null;
  utmCampagne: string | null;
  utmContenu: string | null;
  utmTerme: string | null;
  pageArrivee: string | null;
  referent: string | null;
  premiereSource: string | null;
  premierMedium: string | null;
  premiereCampagne: string | null;
  premierePageArrivee: string | null;
  /** Identifiants de régies : renseignés seulement avec le consentement publicitaire, sinon null. */
  gclid?: string | null;
  gbraid?: string | null;
  wbraid?: string | null;
  fbclid?: string | null;
  fbp?: string | null;
  fbc?: string | null;
}

export interface CommandeCreee {
  numero: string;
  jetonSuivi: string;
  statut: StatutCommande;
  modePaiement: ModePaiement;
  total: number;
  expireLe: string | null;
  urlPaiement: string | null;
  /** Le paiement en ligne n'a pas pu démarrer : la commande existe, le client le reprend depuis le suivi. */
  paiementAReprendre: boolean;
  rejouee: boolean;
}

export interface SuiviCommande {
  numero: string;
  statut: StatutCommande;
  dateCreation: string;
  expireLe: string | null;
  prenomClient: string | null;
  telephoneMasque: string | null;
  modeLivraison: ModeLivraison;
  zoneLivraison: string | null;
  adresseMasquee: string | null;
  modePaiement: ModePaiement;
  /** Livraison prévue (AAAA-MM-JJ) : fixée par l'équipe, sinon estimée depuis la confirmation ; null avant la confirmation ou en retrait. */
  dateLivraisonPrevue?: string | null;
  livraisonFixee?: boolean;
  lignes: {
    sku: string;
    nomProduit: string;
    libelleVariante: string;
    imageUrl: string | null;
    prixUnitaire: number;
    quantite: number;
    totalLigne: number;
    marque: string;
    categorie: string;
    /** Seules les lignes PRODUIT sont des articles des événements de suivi (identifiants des flux). */
    type: 'PRODUIT' | 'PRESTATION' | 'SUPPLEMENT' | 'FRAIS' | 'LIBRE';
    /** En-tête du pack dont la ligne est un composant (« Pack : … »). */
    pack?: string | null;
  }[];
  /** Packs commandés : un seul article chacun dans les événements de suivi. */
  packs?: { sku: string; nom: string; imageUrl: string | null; prixUnitaire: number; quantite: number; total: number }[];
  sousTotal: number;
  fraisLivraison: number;
  remise: number;
  total: number;
  codePromo: string | null;
  etapes: { statut: StatutCommande; date: string }[];
  peutReprendrePaiement: boolean;
  /** Événement de conversion dû : « achat » (paiement en ligne) ou « commande_livraison » (à la livraison). */
  achatASuivre: boolean;
  /** Empreintes SHA-256 pour les conversions améliorées de Google ; null sans consentement publicitaire. */
  conversionAmelioree: {
    emailHache: string | null;
    telephoneHache: string | null;
    prenomHache: string | null;
    nomHache: string | null;
    pays: string | null;
  } | null;
  /** Un paiement reçu ne peut pas être honoré : il sera remboursé. */
  remboursementEnCours: boolean;
  /** Facture émise (paiement confirmé ou livraison encaissée), téléchargeable par le lien de suivi. */
  numeroFacture: string | null;
  numerosAvoirs: string[];
  /** Suppléments constatés à l'installation, facturés à part. */
  numerosFacturesComplementaires: string[];
}

/** Retour de la page de paiement du prestataire : statut vérifié par le serveur, rien d'autre. */
export interface RetourPaiement {
  numero: string;
  statut: 'PAYE' | 'EN_ATTENTE' | 'ECHEC' | 'A_REMBOURSER';
  /** Date limite de paiement (absente une fois la commande payée ou annulée). */
  expireLe: string | null;
  /** Faux si le prestataire n'a pas pu être interrogé : la page réessaie. */
  verifie: boolean;
}
