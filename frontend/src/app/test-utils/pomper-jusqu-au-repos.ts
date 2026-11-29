import { ComponentFixture } from '@angular/core/testing';

/**
 * Fait avancer un test asynchrone jusqu'à son état de repos, sans parier sur un nombre de tours de la boucle d'événements.
 *
 * À chaque tour : répond aux appels HTTP en attente (`repondre` renvoie le nombre d'appels traités), puis regarde si
 * l'application est stable. Les réponses peuvent déclencher de nouveaux appels : on continue tant que cela arrive et on
 * s'arrête après deux tours calmes de suite (aucun appel traité, application stable). Une machine lente ou chargée change
 * le temps que cela prend, jamais le résultat. Un test qui ne se stabilise pas échoue avec un message clair.
 *
 * Ne pas utiliser `fixture.whenStable()` seul : tant qu'un appel reste sans réponse, l'application n'est pas stable.
 */
export async function pomperJusquAuRepos(options: {
  fixture: ComponentFixture<unknown>;
  repondre: () => number;
  toursMax?: number;
}): Promise<void> {
  const toursMax = options.toursMax ?? 200;
  let calmes = 0;
  for (let tour = 0; tour < toursMax; tour++) {
    await new Promise<void>((suite) => setTimeout(suite));
    const traites = options.repondre();
    const stable = await Promise.race([
      options.fixture.whenStable().then(() => true),
      new Promise<boolean>((suite) => setTimeout(() => suite(false))),
    ]);
    calmes = traites === 0 && stable ? calmes + 1 : 0;
    if (calmes >= 2) return;
  }
  throw new Error(`L'application n'est pas revenue au repos après ${toursMax} tours : un appel reste sans réponse ou boucle.`);
}
