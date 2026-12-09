/** Réponses de `/api/pages/{slug}` et `/api/articles/{slug}` (HTML déjà nettoyé par le serveur). */

export interface PageContenu {
  slug: string;
  titre: string;
  contenu: string;
  metaTitre: string | null;
  metaDescription: string | null;
  dateModification: string;
}

export interface ArticlePublic {
  slug: string;
  titre: string;
  extrait: string | null;
  contenu: string | null;
  imageCouverture: string | null;
  nomAuteur: string;
  categorie: { slug: string; nom: string } | null;
  produits: { slug: string; nom: string }[];
  datePublication: string | null;
  dateModification: string;
  metaTitre: string | null;
  metaDescription: string | null;
  /** Chemin canonique si ce n'est pas l'adresse de l'article (guide du calculateur) ; sinon `null`. */
  canonique: string | null;
}
