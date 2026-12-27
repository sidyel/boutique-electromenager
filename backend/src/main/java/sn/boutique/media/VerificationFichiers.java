package sn.boutique.media;

import java.io.IOException;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.apache.tika.exception.TikaException;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.HttpHeaders;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TIFF;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.image.ImageParser;
import org.apache.tika.parser.image.JpegParser;
import org.apache.tika.parser.image.WebPParser;
import org.springframework.stereotype.Component;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Contrôle des images envoyées, avant tout stockage.
 * <ol>
 *   <li>poids maximal ;</li>
 *   <li>type réel détecté par Tika sur les premiers octets (signature), sans tenir compte du nom du fichier ni
 *       du Content-Type annoncé : JPEG, PNG ou WebP, SVG pour le logo seulement, et HEIC/HEIF (iPhone) pour les
 *       photos produit et après-vente, converties en JPEG par Cloudinary à l'envoi ;</li>
 *   <li>dimensions lues dans les en-têtes par les analyseurs de Tika ({@code SOF} JPEG, {@code IHDR} PNG,
 *       {@code VP8}/{@code VP8X} WebP, et {@link DimensionsHeif}) : l'image n'est jamais décodée dans le backend. Une image de plus de
 *       8 000 px de côté est refusée (« bombe de décompression » : quelques Ko qui occupent des gigaoctets une
 *       fois décodés par Cloudinary ou un navigateur), une photo produit de moins de 600 px aussi
 *       (de 600 à 799 px : acceptée, avec un avertissement, voir {@link #avertissement}).</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationFichiers {

    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";
    public static final String WEBP = "image/webp";
    public static final String SVG = "image/svg+xml";
    public static final String HEIC = "image/heic";
    public static final String HEIF = "image/heif";
    /** Plus petit côté conseillé pour une photo produit : en dessous (mais au-dessus du minimum), avertissement. */
    public static final int COTE_CONSEILLE_PRODUIT = 800;
    public static final String AVERTISSEMENT_PHOTO_PETITE =
            "Photo un peu petite : le zoom sera moins net. 800 px conseillés.";

    /** Dit à la personne comment obtenir un JPEG depuis son iPhone. */
    public static final String AIDE_IPHONE = "Sur l'iPhone : Réglages, Appareil photo, Formats, « Le plus compatible », "
            + "puis reprenez la photo : elle sera en JPEG.";

    /** Analyseur choisi explicitement par type : aucun autre format n'est jamais analysé. */
    private static final Map<String, Parser> ANALYSEURS = Map.of(
            JPEG, new JpegParser(),
            PNG, new ImageParser(),
            WEBP, new WebPParser());
    private static final Map<String, String> EXTENSIONS = Map.of(JPEG, "jpg", PNG, "png", WEBP, "webp", SVG, "svg");

    private final Tika tika = new Tika();
    private final ProprietesMedias proprietes;
    private final NettoyeurSvg nettoyeurSvg;

    public FichierVerifie verifierImage(byte[] contenu, UsageImage usage) {
        if (contenu == null || contenu.length == 0) {
            throw refus("FICHIER_VIDE", "Le fichier est vide.");
        }
        String type = tika.detect(contenu);
        if (SVG.equals(type)) {
            return verifierSvg(contenu, usage);
        }
        long tailleMax = proprietes.images().tailleMax().toBytes();
        if (contenu.length > tailleMax) {
            throw refus("FICHIER_TROP_LOURD", "L'image pèse %s Mo, le maximum est %s Mo."
                    .formatted(enMo(contenu.length), enMo(tailleMax)));
        }
        boolean heic = HEIC.equals(type) || HEIF.equals(type);
        if (heic && !usage.heicAccepte()) {
            throw refus("TYPE_NON_AUTORISE",
                    "Les photos HEIC (iPhone) ne sont pas acceptées ici : envoyez un JPEG, PNG ou WebP. " + AIDE_IPHONE);
        }
        Parser analyseur = ANALYSEURS.get(type);
        if (analyseur == null && !heic) {
            throw refus("TYPE_NON_AUTORISE", "Format non accepté (%s) : JPEG, PNG%s%s."
                    .formatted(type, usage.heicAccepte() ? ", WebP ou HEIC" : " ou WebP",
                            usage.svgAccepte() ? ", ou SVG" : ""));
        }
        int largeur;
        int hauteur;
        int plusGrandCote;
        if (heic) {
            DimensionsHeif.Dimensions lues = dimensionsHeif(contenu);
            largeur = lues.largeur();
            hauteur = lues.hauteur();
            plusGrandCote = lues.plusGrandCote();
        } else {
            int[] dimensions = dimensions(analyseur, contenu, type);
            largeur = dimensions[0];
            hauteur = dimensions[1];
            plusGrandCote = Math.max(largeur, hauteur);
        }
        int coteMax = proprietes.images().coteMax();
        if (Math.max(plusGrandCote, Math.max(largeur, hauteur)) > coteMax) {
            throw refus("IMAGE_TROP_GRANDE", "L'image mesure %d × %d px : %d px de côté au maximum."
                    .formatted(largeur, hauteur, coteMax));
        }
        if (usage == UsageImage.PARTAGE
                && (largeur < UsageImage.PARTAGE_LARGEUR_MIN || hauteur < UsageImage.PARTAGE_HAUTEUR_MIN)) {
            throw refus("IMAGE_TROP_PETITE", "L'image de partage mesure %d × %d px : au moins %d × %d px "
                    .formatted(largeur, hauteur, UsageImage.PARTAGE_LARGEUR_MIN, UsageImage.PARTAGE_HAUTEUR_MIN)
                    + "(format conseillé 1200 × 630 px).");
        }
        int coteMin = proprietes.images().coteMinPour(usage);
        if (Math.min(largeur, hauteur) < coteMin) {
            throw refus("IMAGE_TROP_PETITE", "L'image mesure %d × %d px : au moins %d px sur le plus petit côté%s."
                    .formatted(largeur, hauteur, coteMin,
                            usage == UsageImage.PRODUIT ? " pour une photo produit (%d px conseillés)".formatted(COTE_CONSEILLE_PRODUIT) : ""));
        }
        if (usage == UsageImage.FAVICON && largeur != hauteur) {
            throw refus("IMAGE_NON_CARREE", "Le favicon doit être carré (%d × %d px envoyé), au moins %d × %d px."
                    .formatted(largeur, hauteur, coteMin, coteMin));
        }
        // L'extension d'un HEIC est celle du fichier qui sera stocké : un JPEG
        return new FichierVerifie(contenu, type, heic ? "jpg" : EXTENSIONS.get(type), largeur, hauteur);
    }

    /**
     * Avertissement non bloquant sur un fichier accepté : photo produit de moins de {@link #COTE_CONSEILLE_PRODUIT}
     * px sur le plus petit côté (zoom moins net). {@code null} si rien à signaler.
     */
    public static String avertissement(FichierVerifie fichier, UsageImage usage) {
        if (usage != UsageImage.PRODUIT || fichier.largeur() == null || fichier.hauteur() == null) {
            return null;
        }
        return Math.min(fichier.largeur(), fichier.hauteur()) < COTE_CONSEILLE_PRODUIT ? AVERTISSEMENT_PHOTO_PETITE : null;
    }

    private FichierVerifie verifierSvg(byte[] contenu, UsageImage usage) {
        if (!usage.svgAccepte()) {
            throw refus("TYPE_NON_AUTORISE", "Le SVG n'est accepté que pour le logo et le logo sombre. Pour le "
                    + "favicon, envoyer un PNG carré de 512 × 512 px au moins (ses déclinaisons en sont tirées).");
        }
        long tailleMax = proprietes.svg().tailleMax().toBytes();
        if (contenu.length > tailleMax) {
            throw refus("FICHIER_TROP_LOURD", "Le SVG pèse %d Ko, le maximum est %d Ko."
                    .formatted(contenu.length / 1024, tailleMax / 1024));
        }
        NettoyeurSvg.SvgNettoye nettoye = nettoyeurSvg.nettoyer(contenu);
        if (!nettoye.retraits().isEmpty()) {
            log.warn("SVG nettoyé, éléments retirés : {}", nettoye.retraits());
        }
        return new FichierVerifie(nettoye.contenu(), SVG, "svg", null, null);
    }

    private static DimensionsHeif.Dimensions dimensionsHeif(byte[] contenu) {
        try {
            return DimensionsHeif.lire(contenu);
        } catch (IllegalArgumentException e) {
            throw refus("IMAGE_ILLISIBLE", "Photo HEIC illisible ou endommagée. " + AIDE_IPHONE);
        }
    }

    /** Largeur et hauteur lues dans les métadonnées, sans décoder les pixels. */
    private static int[] dimensions(Parser analyseur, byte[] contenu, String type) {
        Metadata metadonnees = new Metadata();
        // L'analyseur PNG (ImageIO) choisit son lecteur d'après ce type : sans lui, aucune dimension
        metadonnees.set(HttpHeaders.CONTENT_TYPE, type);
        try (TikaInputStream flux = TikaInputStream.get(contenu)) {
            analyseur.parse(flux, new DefaultHandler(), metadonnees, new ParseContext());
        } catch (IOException | SAXException | TikaException | RuntimeException e) {
            throw refus("IMAGE_ILLISIBLE", "Image illisible ou endommagée (%s).".formatted(type));
        }
        // JPEG et PNG : clés TIFF ; WebP : clés propres à l'analyseur (metadata-extractor)
        Integer largeur = entier(premiere(metadonnees, TIFF.IMAGE_WIDTH.getName(), "img:Image Width"));
        Integer hauteur = entier(premiere(metadonnees, TIFF.IMAGE_LENGTH.getName(), "img:Image Height"));
        if (largeur == null || hauteur == null || largeur <= 0 || hauteur <= 0) {
            throw refus("IMAGE_ILLISIBLE", "Dimensions de l'image introuvables (%s).".formatted(type));
        }
        return new int[] {largeur, hauteur};
    }

    private static String premiere(Metadata metadonnees, String... cles) {
        for (String cle : cles) {
            if (metadonnees.get(cle) != null) {
                return metadonnees.get(cle);
            }
        }
        return null;
    }

    /** « 4000 », voire « 4000 pixels » selon l'analyseur. */
    private static Integer entier(String valeur) {
        if (valeur == null) {
            return null;
        }
        String chiffres = valeur.strip().split("\\s+")[0];
        try {
            return Integer.valueOf(chiffres);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String enMo(long octets) {
        return "%.1f".formatted(octets / 1_048_576.0).replace('.', ',');
    }

    private static RegleMetierException refus(String code, String message) {
        return new RegleMetierException(code, message);
    }
}
