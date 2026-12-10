package sn.boutique.pack.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.pack.modele.ElementPack;
import sn.boutique.pack.modele.Pack;
import sn.boutique.pack.modele.PhotoPack;

/**
 * Ce que vaut un pack aujourd'hui, calculé sur sa composition (jamais enregistré).
 *
 * @param prixSepare somme des prix courants des éléments achetés séparément
 * @param economie   {@code prixSepare − prix} ; ne s'affiche que si elle est positive
 * @param stock      nombre de packs que le stock des composants permet
 * @param disponible visible, tous les éléments actifs et au moins un pack en stock
 */
public record EtatPack(Pack pack, long prixSepare, long economie, int stock, boolean visible, boolean disponible) {

    public static EtatPack de(Pack pack, Instant instant) {
        long separe = VentilationPack.prixSepare(elements(pack));
        boolean elementsActifs = !pack.getElements().isEmpty() && pack.getElements().stream().allMatch(ElementPack::actif);
        int stock = elementsActifs ? stock(pack) : 0;
        boolean visible = pack.visible(instant);
        return new EtatPack(pack, separe, separe - pack.getPrix(), stock, visible, visible && elementsActifs && stock > 0);
    }

    /** Les éléments dans l'ordre de la ventilation. */
    public static List<VentilationPack.Element> elements(Pack pack) {
        return pack.elementsOrdonnes().stream()
                .map(e -> new VentilationPack.Element(e.prixUnitaire(), e.getQuantite()))
                .toList();
    }

    /** Quantité de chaque variante dans <strong>un</strong> pack. */
    public static Map<VarianteProduit, Integer> besoins(Pack pack) {
        return pack.getElements().stream().filter(ElementPack::estProduit)
                .collect(Collectors.toMap(ElementPack::getVariante, ElementPack::getQuantite, Integer::sum));
    }

    private static int stock(Pack pack) {
        return besoins(pack).entrySet().stream()
                .mapToInt(b -> Math.max(0, b.getKey().getStock()) / b.getValue())
                .min().orElse(0);
    }

    /** Première photo du pack, sinon l'image principale du premier produit qui en a une ; null sans image. */
    public static Image image(Pack pack) {
        return images(pack).stream().findFirst().orElse(null);
    }

    /** Les photos du pack, sinon les images principales de ses produits. */
    public static List<Image> images(Pack pack) {
        if (!pack.getPhotos().isEmpty()) {
            return pack.getPhotos().stream().sorted(Comparator.comparingInt(PhotoPack::getPosition))
                    .map(p -> new Image(p.getUrl(), p.getTexteAlternatif())).toList();
        }
        return pack.getElements().stream().filter(ElementPack::estProduit)
                .flatMap(e -> e.getVariante().getProduit().getMedias().stream().filter(MediaProduit::isPrincipal).limit(1))
                .map(m -> new Image(m.getUrl(), m.getTexteAlternatif()))
                .distinct()
                .toList();
    }

    public record Image(String url, String texteAlternatif) {
    }
}
