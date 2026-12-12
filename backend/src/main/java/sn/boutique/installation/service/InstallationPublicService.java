package sn.boutique.installation.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pages publiques « Installation de {service} à {zone} » : une page par service d'installation actif et par zone où
 * l'installation est proposée. Tout ce qui s'y lit vient des réglages (prix, durée, garantie, délai, déplacement,
 * quartiers) : deux pages ne se ressemblent donc que si deux zones ou deux services ont les mêmes réglages.
 * Les adresses sont déduites des noms ({@code installation/installation-split-1-5-cv/dakar}).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InstallationPublicService {

    public record Lien(String slug, String nom) {
    }

    public record Service(String slug, String nom, String description, String inclus, long prix, int dureeCreneaux,
                          int garantieMois) {
    }

    public record Zone(String slug, String nom, List<String> quartiers, int delaiInstallationJours, int delaiLivraisonJours,
                       long deplacement) {
    }

    public record Index(List<Service> services, List<Zone> zones) {
    }

    public record Page(Service service, Zone zone, List<Lien> autresZones, List<Lien> autresServices) {
    }

    private final JdbcClient jdbc;

    public Index index() {
        return new Index(services(), zones());
    }

    public Optional<Page> page(String slugService, String slugZone) {
        List<Service> services = services();
        List<Zone> zones = zones();
        Optional<Service> service = services.stream().filter(s -> s.slug().equals(slugService)).findFirst();
        Optional<Zone> zone = zones.stream().filter(z -> z.slug().equals(slugZone)).findFirst();
        if (service.isEmpty() || zone.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Page(service.get(), zone.get(),
                zones.stream().filter(z -> !z.slug().equals(slugZone)).map(z -> new Lien(z.slug(), z.nom())).toList(),
                services.stream().filter(s -> !s.slug().equals(slugService)).map(s -> new Lien(s.slug(), s.nom())).toList()));
    }

    /** Toutes les paires (service, zone) : le sitemap et la page d'accueil de la rubrique. */
    public List<String[]> paires() {
        List<String[]> paires = new ArrayList<>();
        List<Zone> zones = zones();
        for (Service s : services()) {
            for (Zone z : zones) {
                paires.add(new String[] {s.slug(), z.slug()});
            }
        }
        return paires;
    }

    List<Service> services() {
        List<Service> liste = new ArrayList<>();
        jdbc.sql("""
                        select nom, coalesce(description, ''), inclus, prix, duree_creneaux, garantie_mois from prestation
                         where actif order by nom, id
                        """)
                .query((rs, i) -> new Service(slug(rs.getString(1)), rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getInt(5), rs.getInt(6)))
                .list().forEach(s -> {
                    if (liste.stream().noneMatch(e -> e.slug().equals(s.slug()))) {
                        liste.add(s);
                    }
                });
        return liste;
    }

    List<Zone> zones() {
        List<Zone> liste = new ArrayList<>();
        jdbc.sql("""
                        select nom, villes_quartiers::text, delai_installation_jours, delai_jours, supplement_deplacement from zone_livraison
                         where actif and installation_disponible order by nom, id
                        """)
                .query((rs, i) -> new Zone(slug(rs.getString(1)), rs.getString(1), quartiers(rs.getString(2)), rs.getInt(3),
                        rs.getInt(4), rs.getLong(5)))
                .list().forEach(z -> {
                    if (liste.stream().noneMatch(e -> e.slug().equals(z.slug()))) {
                        liste.add(z);
                    }
                });
        return liste;
    }

    private static List<String> quartiers(String json) {
        try {
            return new tools.jackson.databind.ObjectMapper().readTree(json).valueStream()
                    .map(n -> n.asString()).filter(s -> !s.isBlank()).toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** « Installation split 1,5 CV » → {@code installation-split-1-5-cv} (sans accent, en minuscules). */
    public static String slug(String texte) {
        String sansAccent = Normalizer.normalize(texte, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return sansAccent.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }
}
