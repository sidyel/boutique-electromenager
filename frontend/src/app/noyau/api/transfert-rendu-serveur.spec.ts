import { TransferState, makeStateKey } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of } from 'rxjs';

import { transmettre } from './transfert-rendu-serveur';

describe('transmettre (rendu serveur → navigateur)', () => {
  let etat: TransferState;
  beforeEach(() => (etat = TestBed.inject(TransferState)));

  it('au rendu serveur : lit la source et range la valeur dans le HTML', async () => {
    const lire = vi.fn(() => of({ numero: 'CMD-1' }));
    expect(await firstValueFrom(transmettre(etat, false, 'suivi:a', lire))).toEqual({ numero: 'CMD-1' });
    expect(lire).toHaveBeenCalledTimes(1);
    expect(etat.hasKey(makeStateKey('suivi:a'))).toBe(true);
  });

  it('dans le navigateur : rejoue la valeur du serveur sans appeler la source, une seule fois', async () => {
    await firstValueFrom(transmettre(etat, false, 'suivi:b', () => of(42)));
    const lire = vi.fn(() => of(7));
    expect(await firstValueFrom(transmettre(etat, true, 'suivi:b', lire))).toBe(42);
    expect(lire).not.toHaveBeenCalled();
    expect(await firstValueFrom(transmettre(etat, true, 'suivi:b', lire))).toBe(7);
  });

  it('dans le navigateur sans valeur transmise : lit la source', async () => {
    expect(await firstValueFrom(transmettre(etat, true, 'suivi:c', () => of('direct')))).toBe('direct');
  });
});
