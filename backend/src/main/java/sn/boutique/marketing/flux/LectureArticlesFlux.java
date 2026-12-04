package sn.boutique.marketing.flux;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.media.TransformationsImages;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Les variantes à diffuser. Exclus : produits masqués ou retirés, variantes inactives, sans prix, ou sans image
 * Cloudinary (les images de démonstration ne comptent pas).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class LectureArticlesFlux {

    static final int TITRE_MAX = 150;
    static final int DESCRIPTION_MAX = 5000;
    private static final int IMAGES_SUPPLEMENTAIRES_MAX = 10;
    private static final int MARQUE_MAX = 70;
    private static final int TYPE_PRODUIT_MAX = 750;

    private final JdbcClient jdbc;
    private final ProprietesBoutique proprietes;

    private record Categorie(Long parent, String nom, String google) {
    }

    private record Image(Long variante, String url) {
    }

    private record Variante(long id, String sku, String libelle, long prix, Long prixBarre, int stock, long produit,
                            String nom, String slug, long categorie, String marque, String etat, String courte,
                            String longue, String gtin, String mpn, int variantesActives) {
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ArticleFlux> lire() {
        Map<Long, Categorie> categories = new HashMap<>();
        jdbc.sql("select id, parent_id, nom, categorie_google from categorie")
                .query(rs -> {
                    categories.put(rs.getLong("id"), new Categorie(rs.getObject("parent_id", Long.class),
                            rs.getString("nom"), rs.getString("categorie_google")));
                });
        Map<Long, List<Image>> images = new HashMap<>();
        jdbc.sql("""
                        select m.produit_id, m.variante_id, m.url
                          from media_produit m join produit p on p.id = m.produit_id
                         where p.actif and p.date_retrait is null and m.type = 'IMAGE'
                         order by m.principal desc, m.position, m.id
                        """)
                .query(rs -> {
                    images.computeIfAbsent(rs.getLong("produit_id"), i -> new ArrayList<>())
                            .add(new Image(rs.getObject("variante_id", Long.class), rs.getString("url")));
                });
        List<Variante> variantes = jdbc.sql("""
                        select v.id, v.sku, v.libelle, v.prix, v.prix_barre, v.stock, p.id as produit, p.nom, p.slug,
                               p.categorie_id, m.nom as marque, p.etat, p.description_courte, p.description_longue,
                               coalesce(v.gtin, p.gtin) as gtin, coalesce(v.mpn, p.mpn) as mpn, count(*) over (partition by p.id) as variantes_actives
                          from variante_produit v
                          join produit p on p.id = v.produit_id
                          join marque m on m.id = p.marque_id
                         where p.actif and p.date_retrait is null and v.actif
                         order by p.id, v.id
                        """)
                .query((rs, i) -> new Variante(rs.getLong("id"), rs.getString("sku"), rs.getString("libelle"),
                        rs.getLong("prix"), rs.getObject("prix_barre", Long.class), rs.getInt("stock"),
                        rs.getLong("produit"), rs.getString("nom"), rs.getString("slug"), rs.getLong("categorie_id"),
                        rs.getString("marque"), rs.getString("etat"), rs.getString("description_courte"),
                        rs.getString("description_longue"), rs.getString("gtin"), rs.getString("mpn"),
                        rs.getInt("variantes_actives")))
                .list();
        List<ArticleFlux> articles = new ArrayList<>(variantes.size());
        for (Variante v : variantes) {
            List<String> adresses = images(v, images.getOrDefault(v.produit(), List.of()));
            if (v.prix() <= 0 || adresses.isEmpty()) {
                continue;
            }
            articles.add(article(v, adresses, categories));
        }
        return articles;
    }

    /** Photos propres à la variante puis photos communes, comme sur la fiche ; jamais celles d'une autre variante. */
    private static List<String> images(Variante v, List<Image> toutes) {
        List<String> propres = toutes.stream().filter(i -> i.variante() != null && i.variante() == v.id())
                .map(Image::url).toList();
        List<String> communes = toutes.stream().filter(i -> i.variante() == null).map(Image::url).toList();
        List<String> adresses = new ArrayList<>(propres);
        adresses.addAll(communes);
        return adresses.stream().map(TransformationsImages::flux).filter(Objects::nonNull).distinct()
                .limit(1 + IMAGES_SUPPLEMENTAIRES_MAX).toList();
    }

    private ArticleFlux article(Variante v, List<String> images, Map<Long, Categorie> categories) {
        String nom = v.nom().toLowerCase(java.util.Locale.FRENCH).startsWith(v.marque().toLowerCase(java.util.Locale.FRENCH))
                ? v.nom() : v.marque() + " " + v.nom();
        String titre = v.variantesActives() > 1 ? nom + " - " + v.libelle() : nom;
        String description = TexteFlux.texteBrut(v.longue());
        if (description.isEmpty()) {
            description = TexteFlux.texteBrut(v.courte());
        }
        boolean promo = v.prixBarre() != null && v.prixBarre() > v.prix();

        List<String> chemin = new ArrayList<>();
        String google = null;
        Long courante = v.categorie();
        // La borne protège d'un cycle saisi en base
        for (int i = 0; courante != null && i < 20; i++) {
            Categorie c = categories.get(courante);
            if (c == null) {
                break;
            }
            chemin.addFirst(c.nom());
            if (google == null && c.google() != null && !c.google().isBlank()) {
                google = c.google().strip();
            }
            courante = c.parent();
        }
        return new ArticleFlux(v.sku(), "produit-" + v.produit(), TexteFlux.borner(titre, TITRE_MAX),
                TexteFlux.borner(description.isEmpty() ? titre : description, DESCRIPTION_MAX),
                proprietes.urlSiteSansBarre() + "/produit/" + v.slug() + "?variante=" + v.id(), images, v.stock(),
                switch (v.etat()) {
                    case "RECONDITIONNE" -> "refurbished";
                    case "OCCASION" -> "used";
                    default -> "new";
                },
                promo ? v.prixBarre() : v.prix(), promo ? v.prix() : null,
                TexteFlux.borner(v.marque(), MARQUE_MAX), TexteFlux.gtinValide(v.gtin()),
                v.mpn() == null || v.mpn().isBlank() ? null : v.mpn().strip(), google,
                TexteFlux.borner(String.join(" > ", chemin), TYPE_PRODUIT_MAX));
    }
}
