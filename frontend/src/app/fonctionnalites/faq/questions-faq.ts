import { QuestionReponse } from '../../noyau/installation/modeles-installation';

/**
 * Questions fréquentes affichées sur `/faq` et reprises dans le JSON-LD (FAQPage). Textes décrivant le fonctionnement réel
 * du site ; à relire par le propriétaire avant ouverture au public (docs/ENGAGEMENTS.md).
 */
export const GROUPES_FAQ: { titre: string; questions: QuestionReponse[] }[] = [
  {
    titre: 'Garantie',
    questions: [
      {
        question: 'Quelle garantie ont mes appareils ?',
        reponse:
          'Chaque produit porte la garantie de son fabricant, dont la durée en mois est indiquée sur sa fiche. Elle court à partir du jour de la livraison. Quand nos techniciens installent l’appareil, l’installation est en plus garantie 12 mois après la fin de l’intervention (la durée exacte est précisée sur chaque service).',
      },
      {
        question: 'Comment savoir si une réparation est gratuite ou payante ?',
        reponse:
          'Dans votre compte, rubrique Après-vente, choisissez la commande et l’appareil : le site calcule la garantie et vous dit, avant l’envoi de la demande, si l’intervention est couverte ou payante. Hors garantie, le déplacement est annoncé à l’avance et les pièces éventuelles sont chiffrées sur place avec votre accord.',
      },
    ],
  },
  {
    titre: 'Livraison et délais',
    questions: [
      {
        question: 'Sous quel délai suis-je livré ?',
        reponse:
          'Le délai dépend de votre zone : il est affiché au panier selon votre quartier. Une fois la commande confirmée, une date de livraison prévue vous est communiquée par e-mail ou par message, et vous êtes prévenu si elle change.',
      },
      {
        question: 'Un appareil est indiqué « Sur commande » : comment ça marche ?',
        reponse:
          'Il n’est pas en stock, mais nous pouvons le faire venir de notre fournisseur. Vous passez commande sans rien payer : nous vérifions d’abord le prix et la disponibilité, puis nous vous demandons un acompte (ou le paiement complet, à votre choix) avec une date limite. Le délai annoncé sur la fiche court à partir de ce versement. Si le fournisseur prend du retard, nous vous annonçons la nouvelle date et vous pouvez annuler : tout ce que vous avez versé vous est remboursé.',
      },
      {
        question: 'Comment suivre ma commande ?',
        reponse:
          'Chaque commande a un lien de suivi, envoyé après la commande, qui fonctionne sans compte. Avec un compte, toutes vos commandes sont réunies dans « Mes commandes ».',
      },
    ],
  },
  {
    titre: 'Installation',
    questions: [
      {
        question: 'Puis-je faire installer mon appareil ?',
        reponse:
          'Oui, là où l’installation est proposée : ajoutez-la à votre panier. Le prix est fixe, vous choisissez le matin ou l’après-midi, et un technicien vient chez vous après la livraison. Le matériel supplémentaire éventuel (par exemple un mètre de liaison de plus) est constaté sur place et facturé au tarif affiché.',
      },
      {
        question: 'Que se passe-t-il si je dois déplacer le rendez-vous ?',
        reponse:
          'Votre lien de rendez-vous permet de choisir un autre créneau libre, jusqu’à 24 heures avant. Plus tard, appelez-nous.',
      },
    ],
  },
  {
    titre: 'Paiement',
    questions: [
      {
        question: 'Comment puis-je payer ?',
        reponse:
          'En ligne par les moyens proposés à la commande, ou à la livraison selon les produits et votre zone. Les moyens disponibles s’affichent à l’étape de paiement.',
      },
      {
        question: 'Puis-je payer en plusieurs fois ?',
        reponse:
          'Pour les achats importants, quand la boutique propose cette option, vous payez un acompte puis le solde, ou en plusieurs échéances. Chaque versement reçu donne lieu à un reçu, et votre lien « Mes versements » montre ce qui est payé et ce qu’il reste à régler.',
      },
    ],
  },
  {
    titre: 'Devis',
    questions: [
      {
        question: 'Quand demander un devis ?',
        reponse:
          'Pour une chambre froide, un équipement de restaurant ou de commerce, ou une installation sur mesure. Décrivez votre besoin et joignez des photos : notre équipe revient vers vous, avec une visite technique si elle est nécessaire. Le devis s’accepte en ligne depuis le lien reçu par e-mail.',
      },
    ],
  },
];

export const TOUTES_LES_QUESTIONS: QuestionReponse[] = GROUPES_FAQ.flatMap((g) => g.questions);
