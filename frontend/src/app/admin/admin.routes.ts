import { Routes } from '@angular/router';

import { gardeEquipe, gardeRoles } from './noyau/garde-equipe';

/**
 * Back-office (rendu côté client uniquement, voir app.routes.server.ts). Hors cadre : connexion de l'équipe et invitation.
 * Dans le cadre : garde « session d'équipe » ; équipe et journal réservés au SUPER_ADMIN (le serveur refuse de toute façon).
 */
export const adminRoutes: Routes = [
  {
    path: 'connexion',
    loadComponent: () => import('./connexion/connexion-equipe').then((m) => m.ConnexionEquipe),
  },
  {
    path: 'invitation',
    loadComponent: () => import('./connexion/invitation').then((m) => m.Invitation),
  },
  {
    path: '',
    canActivate: [gardeEquipe],
    loadComponent: () => import('./cadre/cadre-admin').then((m) => m.CadreAdmin),
    children: [
      {
        path: '',
        loadComponent: () => import('./tableau-de-bord/tableau-de-bord').then((m) => m.TableauDeBord),
      },
      {
        path: 'commandes',
        loadComponent: () => import('./commandes/commandes').then((m) => m.Commandes),
      },
      {
        path: 'commandes/a-confirmer',
        loadComponent: () => import('./commandes/a-confirmer').then((m) => m.AConfirmer),
      },
      {
        path: 'commandes/a-acheter',
        loadComponent: () => import('./commandes/a-acheter').then((m) => m.AAcheter),
      },
      {
        path: 'commandes/:numero',
        loadComponent: () => import('./commandes/commande-detail').then((m) => m.CommandeDetail),
      },
      {
        path: 'produits',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./produits/produits').then((m) => m.ProduitsAdmin),
      },
      {
        path: 'produits/nouveau',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./produits/fiche-produit-admin').then((m) => m.FicheProduitAdmin),
      },
      {
        path: 'produits/import',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./produits/import-catalogue').then((m) => m.ImportCatalogue),
      },
      {
        path: 'produits/:id/medias',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./produits/medias-produit-admin').then((m) => m.MediasProduitAdmin),
      },
      {
        path: 'produits/:id',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./produits/fiche-produit-admin').then((m) => m.FicheProduitAdmin),
      },
      {
        path: 'stock',
        canActivate: [gardeRoles('GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./stock/stock-admin').then((m) => m.StockAdmin),
      },
      {
        path: 'categories',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/categories-admin').then((m) => m.CategoriesAdmin),
      },
      {
        path: 'packs',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/packs-admin').then((m) => m.PacksAdmin),
      },
      {
        path: 'installation',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/installation-admin').then((m) => m.InstallationAdmin),
      },
      {
        path: 'marques',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/marques-admin').then((m) => m.MarquesAdmin),
      },
      {
        path: 'caracteristiques',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/definitions-admin').then((m) => m.DefinitionsAdmin),
      },
      {
        path: 'collections',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./catalogue/collections-admin').then((m) => m.CollectionsAdmin),
      },
      {
        path: 'paiements',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./commandes/paiements-a-rembourser').then((m) => m.PaiementsARembourser),
      },
      {
        path: 'caisse',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/caisse-techniciens').then((m) => m.CaisseTechniciens),
      },
      {
        path: 'ecarts',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./commandes/ecarts').then((m) => m.Ecarts),
      },
      {
        path: 'remises',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./commandes/remises').then((m) => m.Remises),
      },
      {
        path: 'factures',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./commandes/factures').then((m) => m.Factures),
      },
      {
        path: 'codes-promo',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./marketing/codes-promo-admin').then((m) => m.CodesPromoAdmin),
      },
      {
        path: 'bannieres',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./marketing/bannieres-admin').then((m) => m.BannieresAdmin),
      },
      {
        path: 'pages',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./contenu/pages-admin').then((m) => m.PagesAdmin),
      },
      {
        path: 'articles',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./contenu/articles-admin').then((m) => m.ArticlesAdmin),
      },
      {
        path: 'clients',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./relation-client/clients-admin').then((m) => m.ClientsAdmin),
      },
      {
        path: 'avis',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./relation-client/avis-admin').then((m) => m.AvisAdminEcran),
      },
      {
        path: 'sav',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./relation-client/sav-admin').then((m) => m.SavAdmin),
      },
      {
        path: 'messages-a-appeler',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./relation-client/messages-a-appeler-admin').then((m) => m.MessagesAAppelerAdmin),
      },
      {
        path: 'echeancier',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./echeancier/echeancier-admin').then((m) => m.EcheancierAdmin),
      },
      {
        path: 'devis',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./devis/devis-admin').then((m) => m.DevisAdmin),
      },
      {
        path: 'devis/demandes/:id',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./devis/demande-admin').then((m) => m.DemandeAdmin),
      },
      {
        path: 'devis/nouveau',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./devis/editeur-devis').then((m) => m.EditeurDevis),
      },
      {
        path: 'devis/:id',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./devis/editeur-devis').then((m) => m.EditeurDevis),
      },
      {
        path: 'rendez-vous',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/planning-rdv').then((m) => m.PlanningRdv),
      },
      {
        path: 'planning',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/planning-techniciens').then((m) => m.PlanningTechniciens),
      },
      {
        path: 'planning/feuille-de-route',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/feuille-de-route').then((m) => m.FeuilleDeRoute),
      },
      {
        path: 'techniciens',
        canActivate: [gardeRoles('SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/equipe-technique').then((m) => m.EquipeTechnique),
      },
      {
        path: 'disponibilites',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./rendez-vous/disponibilites-admin').then((m) => m.DisponibilitesAdmin),
      },
      {
        path: 'conversions',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./relation-client/conversions-admin').then((m) => m.ConversionsAdmin),
      },
      {
        path: 'parametres',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./parametres/parametres-admin').then((m) => m.ParametresAdmin),
      },
      {
        path: 'reglages-commandes',
        canActivate: [gardeRoles('ADMIN', 'SUPER_ADMIN')],
        loadComponent: () => import('./commandes/reglages-commandes').then((m) => m.ReglagesCommandes),
      },
      {
        path: 'utilisateurs',
        canActivate: [gardeRoles('SUPER_ADMIN')],
        loadComponent: () => import('./utilisateurs/utilisateurs').then((m) => m.Utilisateurs),
      },
      {
        path: 'journal',
        canActivate: [gardeRoles('SUPER_ADMIN')],
        loadComponent: () => import('./journal/journal').then((m) => m.Journal),
      },
      {
        path: 'mon-compte',
        loadComponent: () => import('./mon-compte/mon-compte').then((m) => m.MonCompteAdmin),
      },
    ],
  },
];
