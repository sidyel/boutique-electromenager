/**
 * Exécute `tache` quand la page est chargée ET que le navigateur n'a plus rien d'urgent à faire
 * (`requestIdleCallback`, avec repli sur un court délai pour les navigateurs qui ne l'ont pas, comme Safari).
 *
 * Sert à tout ce qui ne doit pas concurrencer le premier affichage : bandeau de consentement, chargement de
 * Google Tag Manager et du pixel Meta. À appeler dans le navigateur seulement (jamais pendant le rendu serveur).
 *
 * @param delaiMax au plus tard après ce délai (ms) une fois la page chargée, même si le navigateur reste occupé
 */
export function quandInactif(document: Document, tache: () => void, delaiMax = 3000): void {
  const fenetre = document.defaultView;
  if (!fenetre) return;
  const lancer = (): void => {
    const idle = (fenetre as Window & { requestIdleCallback?: typeof requestIdleCallback }).requestIdleCallback;
    if (typeof idle === 'function') idle.call(fenetre, () => tache(), { timeout: delaiMax });
    else fenetre.setTimeout(tache, 200);
  };
  if (document.readyState === 'complete') lancer();
  else fenetre.addEventListener('load', lancer, { once: true });
}
