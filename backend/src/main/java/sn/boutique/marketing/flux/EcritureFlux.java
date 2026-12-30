package sn.boutique.marketing.flux;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * XML RSS 2.0 avec l'espace de noms {@code g} de Google, lu par les deux régies. L'écrivain XML du JDK échappe les
 * textes. Rien sur la livraison (réglée dans les comptes), aucune date : un catalogue inchangé garde le même ETag.
 */
final class EcritureFlux {

    private static final String ESPACE_G = "http://base.google.com/ns/1.0";

    private EcritureFlux() {
    }

    static byte[] ecrire(PlateformeFlux plateforme, String nomSite, String urlSite, List<ArticleFlux> articles) {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory()
                    .createXMLStreamWriter(sortie, StandardCharsets.UTF_8.name());
            xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
            xml.writeCharacters("\n");
            xml.writeStartElement("rss");
            xml.writeNamespace("g", ESPACE_G);
            xml.writeAttribute("version", "2.0");
            xml.writeStartElement("channel");
            element(xml, "title", TexteFlux.valideXml(nomSite));
            element(xml, "link", urlSite);
            element(xml, "description", TexteFlux.valideXml("Catalogue " + nomSite));
            for (ArticleFlux article : articles) {
                if (article.id().length() <= plateforme.longueurMaxId()) {
                    article(xml, plateforme, article);
                }
            }
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Écriture du flux " + plateforme + " impossible", e);
        }
        return sortie.toByteArray();
    }

    private static void article(XMLStreamWriter xml, PlateformeFlux plateforme, ArticleFlux a) throws XMLStreamException {
        xml.writeCharacters("\n");
        xml.writeStartElement("item");
        g(xml, "id", TexteFlux.valideXml(a.id()));
        g(xml, "item_group_id", a.groupe());
        element(xml, "title", a.titre());
        element(xml, "description", a.description());
        element(xml, "link", a.lien());
        g(xml, "image_link", a.images().getFirst());
        for (String image : a.images().subList(1, a.images().size())) {
            g(xml, "additional_image_link", image);
        }
        g(xml, "availability", plateforme.disponibilite(a));
        if (plateforme.dateDeDisponibilite() && a.stock() <= 0 && a.disponibleLe() != null) {
            // ISO 8601 avec le fuseau : Dakar est en UTC toute l'année
            g(xml, "availability_date", a.disponibleLe() + "T00:00+0000");
        }
        g(xml, "condition", a.etat());
        g(xml, "price", a.prix() + " XOF");
        if (a.prixPromo() != null) {
            g(xml, "sale_price", a.prixPromo() + " XOF");
        }
        g(xml, "brand", a.marque());
        if (a.gtin() != null) {
            g(xml, "gtin", a.gtin());
        }
        if (a.mpn() != null) {
            g(xml, "mpn", TexteFlux.valideXml(a.mpn()));
        }
        if (a.gtin() == null && a.mpn() == null) {
            g(xml, "identifier_exists", "no");
        }
        if (a.categorieGoogle() != null) {
            g(xml, "google_product_category", TexteFlux.valideXml(a.categorieGoogle()));
        }
        if (!a.typeProduit().isEmpty()) {
            g(xml, "product_type", a.typeProduit());
        }
        if (a.lot() && plateforme == PlateformeFlux.GOOGLE) {
            g(xml, "is_bundle", "yes");
        }
        xml.writeEndElement();
    }

    private static void element(XMLStreamWriter xml, String nom, String valeur) throws XMLStreamException {
        xml.writeStartElement(nom);
        xml.writeCharacters(valeur);
        xml.writeEndElement();
    }

    private static void g(XMLStreamWriter xml, String nom, String valeur) throws XMLStreamException {
        xml.writeStartElement("g", nom, ESPACE_G);
        xml.writeCharacters(valeur);
        xml.writeEndElement();
    }
}
