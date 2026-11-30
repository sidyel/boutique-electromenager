package sn.boutique.contenu.service;

import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;
import org.springframework.stereotype.Component;

/**
 * Nettoyage du HTML saisi dans l'éditeur (articles et pages), <strong>côté serveur</strong> : le navigateur de
 * l'administrateur n'est jamais une garantie. Le HTML nettoyé est ce qui est enregistré, relu à l'édition et servi au public.
 * <p>
 * Autorisé : titres 2 à 4 (le titre 1 est celui de la page), paragraphes, listes, gras, italique, citations, tableaux,
 * code, images, liens http, https, mailto et tel (avec {@code rel="noopener nofollow"}). Tout le reste est
 * retiré : scripts, iframes, formulaires, styles, gestionnaires d'événements ({@code onclick}…), liens {@code javascript:}.
 */
@Component
public class NettoyeurHtml {

    private static final PolicyFactory POLITIQUE = new HtmlPolicyBuilder()
            .allowElements("h2", "h3", "h4", "p", "br", "hr", "ul", "ol", "li", "strong", "b", "em", "i", "u", "blockquote",
                    "code", "pre", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "figure", "figcaption", "span", "sup", "sub")
            // Un titre 1 saisi est ramené au titre 2 : la page a déjà son titre 1
            .allowElements((nom, attributs) -> "h2", "h1")
            .allowUrlProtocols("https", "http", "mailto", "tel")
            .allowElements("a")
            .allowAttributes("href").onElements("a")
            .allowAttributes("title").onElements("a")
            .requireRelsOnLinks("noopener", "nofollow")
            .allowElements("img")
            .allowAttributes("src", "alt", "title", "width", "height").onElements("img")
            .allowAttributes("colspan", "rowspan").onElements("td", "th")
            .allowAttributes("scope").onElements("th")
            .toFactory();

    /** @return le HTML nettoyé, ou {@code null} si {@code html} est vide */
    public String nettoyer(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        String propre = POLITIQUE.sanitize(html).strip();
        return propre.isEmpty() ? null : propre;
    }

    /** Texte seul (sans balises) : pour mesurer la longueur d'un contenu ou en tirer un extrait. */
    public String texte(String html) {
        if (html == null) {
            return "";
        }
        return org.springframework.web.util.HtmlUtils.htmlUnescape(html.replaceAll("<[^>]*>", " "))
                .replaceAll("[ \\t\\r\\n]+", " ").strip();
    }
}
