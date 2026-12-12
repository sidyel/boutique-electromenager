import { TransferState, makeStateKey } from '@angular/core';
import { Observable, of, tap } from 'rxjs';

/**
 * Transmet une réponse de l'API du rendu serveur au navigateur, sans second appel.
 *
 * Le transfer cache d'Angular refuse toute réponse marquée `Cache-Control: no-store`, `private` ou `no-cache`,
 * ce que font les réponses de suivi (données d'un client, jeton dans l'URL). On les transmet donc ici avec
 * `TransferState` : elles voyagent dans le HTML de la page, déjà servi en `no-store` (nginx) et sans donnée non
 * masquée. Dans le navigateur, la valeur est rejouée de façon synchrone (aucun état vide redessiné par-dessus le
 * HTML du serveur) et utilisée une seule fois.
 */
export function transmettre<T>(
  etat: TransferState,
  enNavigateur: boolean,
  cle: string,
  lire: () => Observable<T>,
): Observable<T> {
  const clef = makeStateKey<T>(cle);
  if (!enNavigateur) return lire().pipe(tap((valeur) => etat.set(clef, valeur)));
  if (!etat.hasKey(clef)) return lire();
  const valeur = etat.get<T | null>(clef, null) as T;
  etat.remove(clef);
  return of(valeur);
}
