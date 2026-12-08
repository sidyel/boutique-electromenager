/** Contraste WCAG 2.x entre deux couleurs « #RRVVBB » : de 1 (identiques) à 21 (noir sur blanc). */
export function contraste(premiere: string, seconde: string): number {
  const [claire, sombre] = [luminance(premiere), luminance(seconde)].sort((a, b) => b - a);
  return (claire + 0.05) / (sombre + 0.05);
}

/** « 4,85:1 » */
export function formaterContraste(valeur: number): string {
  return `${valeur.toFixed(2).replace('.', ',')}:1`;
}

function luminance(hexa: string): number {
  const [rouge, vert, bleu] = [1, 3, 5].map((debut) => {
    const canal = parseInt(hexa.slice(debut, debut + 2), 16) / 255;
    return canal <= 0.04045 ? canal / 12.92 : ((canal + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * rouge + 0.7152 * vert + 0.0722 * bleu;
}
