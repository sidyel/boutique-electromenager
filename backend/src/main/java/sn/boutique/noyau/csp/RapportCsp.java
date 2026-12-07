package sn.boutique.noyau.csp;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ce qui est gardé d'une violation signalée par un navigateur : la directive, l'<strong>origine</strong> bloquée (jamais le
 * chemin ni les paramètres) et la famille de la page. Tout vient d'une requête anonyme : chaque valeur est ramenée à une
 * forme connue, le reste devient « autre ».
 */
record RapportCsp(String directive, String origine, String page, boolean blocage) {

    private static final Set<String> DIRECTIVES = Set.of("default-src", "script-src", "script-src-elem", "script-src-attr",
            "style-src", "style-src-elem", "style-src-attr", "img-src", "font-src", "connect-src", "media-src", "frame-src",
            "child-src", "worker-src", "manifest-src", "object-src", "base-uri", "form-action", "frame-ancestors");
    private static final Set<String> MOTS_CLES = Set.of("inline", "eval", "wasm-eval", "data", "blob", "self");
    /** Premiers segments des adresses du site : tout autre texte (saisie, jeton) n'est pas conservé. */
    private static final Set<String> PAGES = Set.of("admin", "compte", "commande", "panier", "suivi", "produit", "categorie",
            "marque", "recherche", "blog", "collection", "promotions", "nouveautes", "pages", "contact", "favoris", "comparer");
    private static final Pattern HOTE = Pattern.compile("[a-z0-9.-]{1,150}|\\[[0-9a-f:]{2,45}]");

    static RapportCsp de(String directive, String bloque, String document, String disposition) {
        return new RapportCsp(directive(directive), origine(bloque), page(document), "enforce".equals(disposition));
    }

    private static String directive(String valeur) {
        if (valeur == null) {
            return "autre";
        }
        // « violated-directive » peut contenir la liste des sources après le nom
        String nom = valeur.strip().split("\\s", 2)[0].toLowerCase(Locale.ROOT);
        return DIRECTIVES.contains(nom) ? nom : "autre";
    }

    private static String origine(String bloque) {
        if (bloque == null || bloque.isBlank()) {
            return "autre";
        }
        String valeur = bloque.strip().toLowerCase(Locale.ROOT);
        if (MOTS_CLES.contains(valeur)) {
            return valeur;
        }
        int deuxPoints = valeur.indexOf(':');
        if (deuxPoints < 0) {
            return "autre";
        }
        String schema = valeur.substring(0, deuxPoints);
        if (schema.endsWith("-extension")) {
            return "extension du navigateur";
        }
        if (schema.equals("data") || schema.equals("blob")) {
            return schema;
        }
        if (!Set.of("http", "https", "ws", "wss").contains(schema)) {
            return "autre";
        }
        URI adresse = lire(valeur);
        if (adresse == null || adresse.getHost() == null || !HOTE.matcher(adresse.getHost()).matches()) {
            return "autre";
        }
        return schema + "://" + adresse.getHost() + (adresse.getPort() < 0 ? "" : ":" + adresse.getPort());
    }

    private static String page(String document) {
        URI adresse = document == null ? null : lire(document.strip().split("[?#]", 2)[0]);
        String chemin = adresse == null ? null : adresse.getPath();
        if (chemin == null) {
            return "autre";
        }
        if (chemin.isEmpty() || chemin.equals("/")) {
            return "accueil";
        }
        String premier = chemin.substring(1).split("/", 2)[0];
        return PAGES.contains(premier) ? premier : "autre";
    }

    private static URI lire(String texte) {
        try {
            return URI.create(texte);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
