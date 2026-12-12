import { formaterPrixFcfa } from '../../partage/pipes/prix-fcfa.pipe';
import { PageInstallationDonnees, QuestionReponse } from '../../noyau/installation/modeles-installation';

const CRENEAUX = (n: number): string => (n >= 2 ? 'une journée entière' : 'une demi-journée');

/**
 * Questions de la page « service × zone », écrites à partir des réglages : prix, durée, garantie, délai et déplacement
 * viennent de la base, pas d'un texte commun à toutes les pages. Affichées à l'écran ET reprises dans le JSON-LD.
 */
export function questionsInstallation(d: PageInstallationDonnees): QuestionReponse[] {
  const { service: s, zone: z } = d;
  return [
    {
      question: `Combien coûte « ${s.nom} » à ${z.nom} ?`,
      reponse:
        `Le prix de la prestation est de ${formaterPrixFcfa(s.prix)}, fixe et annoncé avant la commande.` +
        (z.deplacement > 0
          ? ` À ${z.nom}, un déplacement de ${formaterPrixFcfa(z.deplacement)} s’ajoute une fois par visite.`
          : ` À ${z.nom}, le déplacement du technicien n’est pas facturé en plus.`) +
        ' Un matériel en plus (par exemple un mètre de liaison au-delà de ce qui est inclus) est constaté sur place et facturé au tarif affiché.',
    },
    {
      question: `Sous quel délai le technicien peut-il venir à ${z.nom} ?`,
      reponse:
        z.delaiInstallationJours > 0
          ? `Comptez au minimum ${z.delaiInstallationJours} jour${z.delaiInstallationJours > 1 ? 's' : ''} après votre commande, et jamais avant la livraison de l’appareil. Vous choisissez le matin ou l’après-midi au moment de commander.`
          : `À ${z.nom}, l’installation peut avoir lieu dès la livraison de l’appareil. Vous choisissez le matin ou l’après-midi au moment de commander.`,
    },
    {
      question: 'Combien de temps dure l’intervention et que comprend-elle ?',
      reponse:
        `Prévoyez ${CRENEAUX(s.dureeCreneaux)}.` + (s.inclus.trim() ? ` Sont inclus : ${s.inclus.trim()}.` : '') +
        ` L’installation est garantie ${s.garantieMois} mois à compter de la fin de l’intervention.`,
    },
  ];
}
