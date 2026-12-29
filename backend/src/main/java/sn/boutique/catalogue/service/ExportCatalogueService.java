package sn.boutique.catalogue.service;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.ValeurCaracteristique;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.noyau.csv.CelluleCsv;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Export CSV du catalogue : mêmes colonnes que l'import (on peut corriger le fichier puis le réimporter). Toutes les
 * cellules texte passent par {@link CelluleCsv#securisee} contre l'injection de formules dans Excel ; l'import retire
 * l'apostrophe ajoutée. Le stock figure en lecture seule (il ne s'importe pas).
 */
@Service
@RequiredArgsConstructor
public class ExportCatalogueService {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final List<String> FIXES = List.of("sku", "ancien_sku", "produit_slug", "nom", "marque", "categorie",
            "etat", "garantie_mois", "gtin", "mpn", "description_courte", "description_longue", "meta_titre",
            "meta_description", "libelle_variante", "attributs", "prix", "prix_barre", "poids_grammes", "quantite_max",
            "seuil_alerte", "variante_active", "variante_gtin", "variante_mpn", "classe_livraison",
            "variante_classe_livraison", "prestation", "variante_prestation", "sur_commande", "delai_sur_commande_jours");

    private final VarianteProduitDepot varianteDepot;
    private final ProprietesImportCatalogue proprietes;

    @Transactional(readOnly = true)
    public byte[] exporter() {
        List<VarianteProduit> variantes = varianteDepot.listerPourExport(Pageable.ofSize(proprietes.lignesMaxExport() + 1));
        if (variantes.size() > proprietes.lignesMaxExport()) {
            throw new RegleMetierException("EXPORT_TROP_LONG", "Le catalogue dépasse %d variantes : l'export est limité à ce nombre."
                    .formatted(proprietes.lignesMaxExport()));
        }
        Set<String> cles = new LinkedHashSet<>();
        Map<Long, Map<String, String>> parProduit = new LinkedHashMap<>();
        Set<String> clesVariantes = new LinkedHashSet<>();
        Map<Long, Map<String, String>> parVariante = new LinkedHashMap<>();
        for (VarianteProduit v : variantes) {
            for (ValeurCaracteristique c : v.getProduit().getCaracteristiques()) {
                if (CaracteristiquesAdmin.estPortee(c, v)) {
                    parVariante.computeIfAbsent(v.getId(), id -> new LinkedHashMap<>())
                            .put(c.getDefinition().getCle(), MiseEnFormeCatalogue.valeurBrute(c));
                    clesVariantes.add(c.getDefinition().getCle());
                }
            }
            parProduit.computeIfAbsent(v.getProduit().getId(), id -> {
                Map<String, String> valeurs = new LinkedHashMap<>();
                for (ValeurCaracteristique c : v.getProduit().getCaracteristiques()) {
                    if (c.getVariante() == null) {
                        valeurs.put(c.getDefinition().getCle(), MiseEnFormeCatalogue.valeurBrute(c));
                        cles.add(c.getDefinition().getCle());
                    }
                }
                return valeurs;
            });
        }
        StringBuilder csv = new StringBuilder();
        List<String> entetes = new java.util.ArrayList<>(FIXES);
        entetes.add("stock");
        cles.forEach(c -> entetes.add(ImportCatalogueService.PREFIXE_CARACTERISTIQUE + c));
        clesVariantes.forEach(c -> entetes.add(ImportCatalogueService.PREFIXE_CARACTERISTIQUE_VARIANTE + c));
        csv.append(String.join(";", entetes)).append("\r\n");
        for (VarianteProduit v : variantes) {
            Produit p = v.getProduit();
            Map<String, String> car = parProduit.get(p.getId());
            Map<String, String> ligne = new LinkedHashMap<>();
            ligne.put("sku", v.getSku());
            ligne.put("ancien_sku", "");
            ligne.put("produit_slug", p.getSlug());
            ligne.put("nom", p.getNom());
            ligne.put("marque", p.getMarque().getSlug());
            ligne.put("categorie", p.getCategorie().getSlug());
            ligne.put("etat", p.getEtat().name());
            ligne.put("garantie_mois", String.valueOf(p.getGarantieMois()));
            ligne.put("gtin", p.getGtin());
            ligne.put("mpn", p.getMpn());
            ligne.put("description_courte", p.getDescriptionCourte());
            ligne.put("description_longue", p.getDescriptionLongue());
            ligne.put("meta_titre", p.getMetaTitre());
            ligne.put("meta_description", p.getMetaDescription());
            ligne.put("libelle_variante", v.getLibelle());
            ligne.put("attributs", v.getAttributs().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining("|")));
            ligne.put("prix", String.valueOf(v.getPrix()));
            ligne.put("prix_barre", v.getPrixBarre() == null ? "" : String.valueOf(v.getPrixBarre()));
            ligne.put("poids_grammes", v.getPoidsGrammes() == null ? "" : String.valueOf(v.getPoidsGrammes()));
            ligne.put("quantite_max", v.getQuantiteMax() == null ? "" : String.valueOf(v.getQuantiteMax()));
            ligne.put("seuil_alerte", String.valueOf(v.getSeuilAlerte()));
            ligne.put("variante_active", v.isActif() ? "oui" : "non");
            ligne.put("variante_gtin", v.getGtin());
            ligne.put("variante_mpn", v.getMpn());
            ligne.put("classe_livraison", p.getClasseLivraison() == null ? "" : p.getClasseLivraison().name());
            ligne.put("variante_classe_livraison", v.getClasseLivraison() == null ? "" : v.getClasseLivraison().name());
            ligne.put("sur_commande", v.isSurCommande() ? "oui" : "non");
            ligne.put("delai_sur_commande_jours", v.getDelaiSurCommandeJours() == null ? "" : String.valueOf(v.getDelaiSurCommandeJours()));
            // Relu tel quel par l'import : « AUCUNE », « PRODUIT » ou le code de la prestation
            ligne.put("prestation", p.getPrestation() == null ? ReglageInstallationVariante.AUCUNE : p.getPrestation().getCode());
            ligne.put("variante_prestation", v.reglageInstallation());
            ligne.put("stock", String.valueOf(v.getStock()));
            cles.forEach(c -> ligne.put(ImportCatalogueService.PREFIXE_CARACTERISTIQUE + c, car.get(c)));
            Map<String, String> propres = parVariante.getOrDefault(v.getId(), Map.of());
            clesVariantes.forEach(c -> ligne.put(ImportCatalogueService.PREFIXE_CARACTERISTIQUE_VARIANTE + c, propres.get(c)));
            csv.append(entetes.stream().map(e -> cellule(ligne.get(e))).collect(Collectors.joining(";"))).append("\r\n");
        }
        byte[] texte = csv.toString().getBytes(StandardCharsets.UTF_8);
        byte[] octets = new byte[BOM.length + texte.length];
        System.arraycopy(BOM, 0, octets, 0, BOM.length);
        System.arraycopy(texte, 0, octets, BOM.length, texte.length);
        return octets;
    }

    private static String cellule(String valeur) {
        return CelluleCsv.securisee(valeur);
    }
}
