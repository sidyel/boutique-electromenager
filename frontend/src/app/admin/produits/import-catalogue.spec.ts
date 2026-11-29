import { verifierFichierImport } from './import-catalogue';

describe('verifierFichierImport', () => {
  it('accepte un CSV de taille raisonnable', () => {
    expect(verifierFichierImport({ name: 'catalogue.csv', size: 1024 })).toBeNull();
  });

  it('refuse un autre format, un fichier vide et un fichier de plus de 5 Mo', () => {
    expect(verifierFichierImport({ name: 'catalogue.xlsx', size: 1024 })).toContain('.csv');
    expect(verifierFichierImport({ name: 'a.csv', size: 0 })).toContain('vide');
    expect(verifierFichierImport({ name: 'a.csv', size: 5 * 1024 * 1024 + 1 })).toContain('5 Mo');
  });
});
