package sn.boutique.media;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Dimensions d'une photo HEIC ou HEIF (format par défaut des iPhone), lues dans les boîtes du fichier sans jamais
 * décoder l'image : {@code meta/pitm} désigne l'image principale, {@code meta/iprp/ipma} ses propriétés,
 * {@code ispe} sa taille et {@code irot} sa rotation.
 * <p>
 * Une photo d'iPhone est découpée en tuiles de 512 px : seule la propriété de l'image principale donne sa vraie taille.
 */
final class DimensionsHeif {

    /** @param plusGrandCote plus grand côté déclaré par n'importe quelle image du fichier (protection) */
    record Dimensions(int largeur, int hauteur, int plusGrandCote) {
    }

    private record Boite(String type, int debut, int fin) {
    }

    /** Une photo en compte une dizaine ; au-delà, le fichier est fabriqué pour occuper le serveur. */
    private static final int BOITES_MAX = 2000;

    private DimensionsHeif() {
    }

    /** @throws IllegalArgumentException si la structure est absente ou incohérente */
    static Dimensions lire(byte[] contenu) {
        try {
            ByteBuffer o = ByteBuffer.wrap(contenu);
            Boite meta = unique(boites(o, 0, contenu.length), "meta");
            // « meta » commence par 4 octets de version et d'options
            List<Boite> dansMeta = boites(o, meta.debut() + 4, meta.fin());
            Boite pitm = unique(dansMeta, "pitm");
            long principale = o.get(pitm.debut()) == 0 ? o.getShort(pitm.debut() + 4) & 0xffffL
                    : o.getInt(pitm.debut() + 4) & 0xffffffffL;
            Boite iprp = unique(dansMeta, "iprp");
            List<Boite> dansIprp = boites(o, iprp.debut(), iprp.fin());
            Boite ipco = unique(dansIprp, "ipco");
            List<Boite> proprietes = boites(o, ipco.debut(), ipco.fin());

            int plusGrandCote = 0;
            for (Boite p : proprietes) {
                if ("ispe".equals(p.type())) {
                    plusGrandCote = Math.max(plusGrandCote,
                            Math.max(positif(o.getInt(p.debut() + 4)), positif(o.getInt(p.debut() + 8))));
                }
            }

            int largeur = 0;
            int hauteur = 0;
            boolean tournee = false;
            for (int index : associees(o, unique(dansIprp, "ipma"), principale)) {
                Boite p = proprietes.get(index - 1);
                if ("ispe".equals(p.type())) {
                    largeur = positif(o.getInt(p.debut() + 4));
                    hauteur = positif(o.getInt(p.debut() + 8));
                } else if ("irot".equals(p.type())) {
                    tournee = (o.get(p.debut()) & 1) == 1;
                }
            }
            if (largeur == 0 || hauteur == 0) {
                throw new IllegalArgumentException("taille de l'image principale absente");
            }
            return tournee ? new Dimensions(hauteur, largeur, plusGrandCote)
                    : new Dimensions(largeur, hauteur, plusGrandCote);
        } catch (IndexOutOfBoundsException e) {
            throw new IllegalArgumentException("fichier tronqué", e);
        }
    }

    /** Numéros (à partir de 1) des propriétés de l'élément demandé. */
    private static List<Integer> associees(ByteBuffer o, Boite ipma, long element) {
        int position = ipma.debut();
        int version = o.get(position);
        boolean indexSur16Bits = (o.get(position + 3) & 1) == 1;
        long entrees = o.getInt(position + 4) & 0xffffffffL;
        position += 8;
        for (long i = 0; i < entrees && position < ipma.fin(); i++) {
            long id = version < 1 ? o.getShort(position) & 0xffffL : o.getInt(position) & 0xffffffffL;
            position += version < 1 ? 2 : 4;
            int nombre = o.get(position++) & 0xff;
            List<Integer> index = new ArrayList<>(nombre);
            for (int j = 0; j < nombre; j++) {
                // Le bit de poids fort indique une propriété « essentielle »
                int valeur = indexSur16Bits ? o.getShort(position) & 0x7fff : o.get(position) & 0x7f;
                position += indexSur16Bits ? 2 : 1;
                if (valeur > 0) {
                    index.add(valeur);
                }
            }
            if (id == element) {
                return index;
            }
        }
        return List.of();
    }

    private static List<Boite> boites(ByteBuffer o, int debut, int fin) {
        List<Boite> boites = new ArrayList<>();
        int position = debut;
        while (position + 8 <= fin) {
            long taille = o.getInt(position) & 0xffffffffL;
            byte[] nom = new byte[4];
            o.get(position + 4, nom);
            int entete = 8;
            if (taille == 1) {
                taille = o.getLong(position + 8);
                entete = 16;
            } else if (taille == 0) {
                taille = (long) fin - position;
            }
            if (taille < entete || taille > (long) fin - position) {
                throw new IllegalArgumentException("boîte de taille incohérente");
            }
            if (boites.size() >= BOITES_MAX) {
                throw new IllegalArgumentException("trop de boîtes");
            }
            boites.add(new Boite(new String(nom, StandardCharsets.US_ASCII), position + entete,
                    (int) (position + taille)));
            position += (int) taille;
        }
        return boites;
    }

    private static Boite unique(List<Boite> boites, String type) {
        return boites.stream().filter(b -> type.equals(b.type())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("boîte « " + type + " » absente"));
    }

    private static int positif(int valeur) {
        if (valeur <= 0) {
            throw new IllegalArgumentException("dimension invalide");
        }
        return valeur;
    }
}
