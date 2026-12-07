package sn.boutique.noyau.csp;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compteurs des violations de la CSP, pour décider du passage de l'observation au blocage (commande serveur {@code csp}).
 */
@Service
@RequiredArgsConstructor
public class RapportsCspService {

    /** Combinaisons différentes gardées par jour : un flot de rapports inventés ne remplit pas la base. */
    static final int COMBINAISONS_PAR_JOUR = 500;
    static final int RAPPORTS_PAR_ENVOI = 20;
    private static final int CONSERVATION_JOURS = 90;

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;
    private final Clock horloge;

    /** Total d'une violation sur la période. */
    public record Resume(String directive, String origine, String pages, boolean blocage, long nombre, LocalDate dernierJour) {
    }

    /** Enregistre le contenu d'un envoi ({@code report-uri} ou Reporting API) ; un contenu illisible est ignoré. */
    public void enregistrer(byte[] corps) {
        for (RapportCsp rapport : lire(corps)) {
            ajouter(rapport);
        }
    }

    List<RapportCsp> lire(byte[] corps) {
        JsonNode racine;
        try {
            racine = jsonMapper.readTree(new String(corps, StandardCharsets.UTF_8));
        } catch (JacksonException e) {
            return List.of();
        }
        List<RapportCsp> rapports = new ArrayList<>();
        JsonNode ancien = racine.path("csp-report");
        if (ancien.isObject()) {
            String directive = texte(ancien, "effective-directive");
            rapports.add(RapportCsp.de(directive != null ? directive : texte(ancien, "violated-directive"),
                    texte(ancien, "blocked-uri"), texte(ancien, "document-uri"), texte(ancien, "disposition")));
        } else if (racine.isArray()) {
            for (JsonNode envoi : racine) {
                JsonNode violation = envoi.path("body");
                if (rapports.size() < RAPPORTS_PAR_ENVOI && "csp-violation".equals(texte(envoi, "type"))) {
                    rapports.add(RapportCsp.de(texte(violation, "effectiveDirective"), texte(violation, "blockedURL"),
                            texte(violation, "documentURL"), texte(violation, "disposition")));
                }
            }
        }
        return rapports;
    }

    private static String texte(JsonNode objet, String champ) {
        JsonNode valeur = objet.path(champ);
        return valeur.isString() ? valeur.stringValue() : null;
    }

    private void ajouter(RapportCsp rapport) {
        var instant = horloge.instant();
        Date jour = Date.valueOf(LocalDate.ofInstant(instant, ZoneOffset.UTC));
        jdbc.sql("""
                        insert into rapport_csp (jour, directive, origine, page, blocage, nombre, dernier)
                        select :jour, :directive, :origine, :page, :blocage, 1, :dernier
                         where (select count(*) from rapport_csp where jour = :jour) < :maximum
                            or exists (select 1 from rapport_csp where jour = :jour and directive = :directive
                                       and origine = :origine and page = :page and blocage = :blocage)
                        on conflict (jour, directive, origine, page, blocage)
                        do update set nombre = rapport_csp.nombre + 1, dernier = excluded.dernier""")
                .param("jour", jour)
                .param("directive", rapport.directive())
                .param("origine", rapport.origine())
                .param("page", rapport.page())
                .param("blocage", rapport.blocage())
                .param("dernier", Timestamp.from(instant))
                .param("maximum", COMBINAISONS_PAR_JOUR)
                .update();
    }

    public List<Resume> resumer(int jours) {
        return jdbc.sql("""
                        select directive, origine, string_agg(distinct page, ', ' order by page) as pages, blocage,
                               sum(nombre) as nombre, max(jour) as dernier_jour
                          from rapport_csp where jour >= :depuis
                         group by directive, origine, blocage
                         order by sum(nombre) desc, directive, origine""")
                .param("depuis", Date.valueOf(jourIlYA(jours)))
                .query((ligne, numero) -> new Resume(ligne.getString("directive"), ligne.getString("origine"),
                        ligne.getString("pages"), ligne.getBoolean("blocage"), ligne.getLong("nombre"),
                        ligne.getDate("dernier_jour").toLocalDate()))
                .list();
    }

    @Scheduled(cron = "0 20 4 * * *")
    public void purger() {
        jdbc.sql("delete from rapport_csp where jour < :limite")
                .param("limite", Date.valueOf(jourIlYA(CONSERVATION_JOURS)))
                .update();
    }

    private LocalDate jourIlYA(int jours) {
        return LocalDate.ofInstant(horloge.instant(), ZoneOffset.UTC).minusDays(jours);
    }
}
