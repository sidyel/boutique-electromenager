package sn.boutique.pack.service;

import java.text.Normalizer;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.dto.ImageReponse;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.pack.depot.PackDepot;
import sn.boutique.pack.dto.PackPublic;
import sn.boutique.pack.modele.ElementPack;
import sn.boutique.pack.modele.Pack;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;

/** Lecture publique des packs : liste, recherche, fiche. Seuls les packs actifs et dans leurs dates sont montrés. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PackService {

    private static final Pattern DIACRITIQUES = Pattern.compile("\\p{M}+");

    private final PackDepot depot;
    private final ParametresSiteDepot parametresDepot;
    private final Clock horloge;

    /**
     * Les packs disponibles d'abord.
     *
     * @param categorie slug d'un rayon : packs contenant un produit de ce rayon ou de ses sous-rayons ; null pour tous
     * @param recherche mots cherchés dans le nom, le résumé et les produits du pack ; null pour tous
     */
    public List<PackPublic.Resume> lister(String categorie, String recherche) {
        List<String> mots = recherche == null || recherche.isBlank() ? List.of()
                : List.of(normaliser(recherche).split("\\s+"));
        return depot.findByActifTrueOrderByNomAsc().stream()
                .map(p -> EtatPack.de(p, horloge.instant()))
                .filter(EtatPack::visible)
                .filter(e -> categorie == null || categorie.isBlank() || dansLeRayon(e.pack(), categorie))
                .filter(e -> mots.stream().allMatch(texte(e.pack())::contains))
                .sorted((a, b) -> Boolean.compare(b.disponible(), a.disponible()))
                .map(PackService::resume)
                .toList();
    }

    public PackPublic.Fiche trouverParSlug(String slug) {
        EtatPack etat = depot.findBySlug(slug)
                .map(p -> EtatPack.de(p, horloge.instant()))
                .filter(EtatPack::visible)
                .orElseThrow(() -> new RessourceIntrouvableException("Pack", slug));
        Pack p = etat.pack();
        int limite = parametresDepot.findById(ParametresSite.ID_UNIQUE)
                .map(ParametresSite::getQuantiteMaxParLigne).orElse(5);
        boolean economise = etat.economie() > 0;
        return new PackPublic.Fiche(p.getId(), p.getSlug(), p.getSku(), p.getNom(), p.getDescriptionCourte(),
                p.getDescription(),
                EtatPack.images(p).stream().map(i -> new ImageReponse(i.url(), i.texteAlternatif())).toList(),
                p.getPrix(), economise ? etat.economie() : null, economise ? etat.prixSepare() : null, etat.disponible(),
                etat.disponible() ? Math.min(etat.stock(), limite) : 0, p.avecInstallation(), p.getDureeCreneaux(),
                p.elementsOrdonnes().stream().map(PackService::element).toList(), p.getMetaTitre(),
                p.getMetaDescription(), p.getDateFin());
    }

    private static PackPublic.Resume resume(EtatPack etat) {
        Pack p = etat.pack();
        EtatPack.Image image = EtatPack.image(p);
        return new PackPublic.Resume(p.getId(), p.getSlug(), p.getSku(), p.getNom(), p.getDescriptionCourte(),
                image == null ? null : new ImageReponse(image.url(), image.texteAlternatif()), p.getPrix(),
                etat.economie() > 0 ? etat.economie() : null, etat.disponible(), p.avecInstallation(),
                p.elementsOrdonnes().stream().map(PackService::element)
                        .map(e -> e.quantite() > 1 ? e.quantite() + " × " + e.nom() : e.nom()).toList());
    }

    private static PackPublic.Element element(ElementPack e) {
        if (!e.estProduit()) {
            return new PackPublic.Element(e.getPrestation().getNom(), null, e.getQuantite(), null, null, true,
                    e.getPrestation().getInclus());
        }
        var produit = e.getVariante().getProduit();
        ImageReponse image = produit.getMedias().stream().filter(MediaProduit::isPrincipal).findFirst()
                .map(m -> new ImageReponse(m.getUrl(), m.getTexteAlternatif())).orElse(null);
        // Un produit masqué n'a plus de page : pas de lien mort
        return new PackPublic.Element(produit.getNom(), e.getVariante().getLibelle(), e.getQuantite(),
                e.actif() ? produit.getSlug() : null, image, false, null);
    }

    private static boolean dansLeRayon(Pack pack, String slug) {
        return pack.getElements().stream().filter(ElementPack::estProduit).anyMatch(e -> {
            Categorie c = e.getVariante().getProduit().getCategorie();
            // La borne protège d'un cycle saisi en base
            for (int i = 0; c != null && i < 20; i++, c = c.getParent()) {
                if (c.getSlug().equals(slug)) {
                    return true;
                }
            }
            return false;
        });
    }

    private static String texte(Pack pack) {
        StringBuilder texte = new StringBuilder("pack ").append(pack.getNom()).append(' ')
                .append(pack.getDescriptionCourte() == null ? "" : pack.getDescriptionCourte());
        pack.getElements().stream().filter(ElementPack::estProduit)
                .forEach(e -> texte.append(' ').append(e.getVariante().getProduit().getNom()));
        return normaliser(texte.toString());
    }

    private static String normaliser(String texte) {
        return DIACRITIQUES.matcher(Normalizer.normalize(texte.strip(), Normalizer.Form.NFD)).replaceAll("")
                .toLowerCase(Locale.ROOT);
    }
}
