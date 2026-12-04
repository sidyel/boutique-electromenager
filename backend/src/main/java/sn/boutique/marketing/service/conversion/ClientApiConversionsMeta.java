package sn.boutique.marketing.service.conversion;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Envoi d'un événement à l'API Conversions de Meta :
 * {@code POST {base}/{version}/{pixel}/events}, champs de formulaire {@code data}, {@code access_token} et, en
 * mode test, {@code test_event_code} (forme de l'exemple officiel). Le jeton n'est jamais dans l'adresse (il
 * finirait dans des journaux) et le résumé rendu est nettoyé de toute donnée personnelle.
 */
@Component
public class ClientApiConversionsMeta {

    /** Codes d'erreur « temporaires » de l'API Graph (page « Error Handling ») : à réessayer. */
    private static final Set<Integer> CODES_TEMPORAIRES = Set.of(1, 2, 4, 17, 341, 368);
    /** Jeton ou droits : corrigeable dans la configuration, on réessaie tant que l'événement n'est pas périmé. */
    private static final Set<Integer> CODES_ACCES = Set.of(10, 102, 190);
    private static final int RESUME_MAX = 400;
    private static final Pattern EMAIL = Pattern.compile("[^\\s\"']+@[^\\s\"']+");
    private static final Pattern EMPREINTE = Pattern.compile("(?i)\\b[0-9a-f]{32,}\\b");
    private static final Pattern NUMERO_LONG = Pattern.compile("\\+?\\d{8,}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * @param succes      Meta a accepté l'événement
     * @param reessayable un nouvel essai a un sens (réseau, panne, limite de débit, accès à corriger)
     * @param resume      pour le journal d'administration : statut, code, identifiant de trace ; sans donnée personnelle
     */
    public record Resultat(boolean succes, boolean reessayable, String resume) {
    }

    private final ProprietesMetaCapi proprietes;
    private final RestClient client;

    @Autowired
    public ClientApiConversionsMeta(ProprietesMetaCapi proprietes) {
        this(proprietes, RestClient.builder().requestFactory(fabrique(proprietes)));
    }

    /** Pour les tests de contrat : le constructeur de requêtes est lié à un faux serveur. */
    public ClientApiConversionsMeta(ProprietesMetaCapi proprietes, RestClient.Builder constructeur) {
        this.proprietes = proprietes;
        this.client = constructeur.build();
    }

    private static JdkClientHttpRequestFactory fabrique(ProprietesMetaCapi proprietes) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(proprietes.delaiConnexion())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory fabrique = new JdkClientHttpRequestFactory(http);
        fabrique.setReadTimeout(proprietes.delaiLecture());
        return fabrique;
    }

    public Resultat envoyer(String idPixel, Map<String, Object> evenement) {
        MultiValueMap<String, Object> formulaire = new LinkedMultiValueMap<>();
        formulaire.add("data", JSON.writeValueAsString(List.of(evenement)));
        formulaire.add("access_token", proprietes.jetonAcces());
        if (!proprietes.codeTest().isBlank()) {
            formulaire.add("test_event_code", proprietes.codeTest().strip());
        }
        URI adresse = URI.create(proprietes.urlBase() + "/" + proprietes.versionGraph() + "/" + idPixel + "/events");
        try {
            return client.post().uri(adresse)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(formulaire)
                    .exchange((requete, reponse) -> interpreter(reponse.getStatusCode().value(), lire(reponse.getBody())));
        } catch (RestClientException e) {
            // Le message d'une exception réseau peut reprendre la requête : seul son type est gardé
            return new Resultat(false, true, "Échec réseau (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static String lire(java.io.InputStream corps) {
        try {
            return StreamUtils.copyToString(corps, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private Resultat interpreter(int statut, String corps) {
        JsonNode racine = null;
        try {
            racine = corps.isBlank() ? null : JSON.readTree(corps);
        } catch (JacksonException e) {
            // Réponse non JSON (page d'erreur d'un intermédiaire) : seul le statut compte
        }
        StringBuilder resume = new StringBuilder("HTTP ").append(statut);
        if (statut >= 200 && statut < 300) {
            if (racine != null) {
                ajouter(resume, "events_received", racine.path("events_received"));
                ajouter(resume, "fbtrace_id", racine.path("fbtrace_id"));
            }
            return new Resultat(true, false, nettoyer(resume.toString()));
        }
        int code = -1;
        if (racine != null) {
            JsonNode erreur = racine.path("error");
            code = erreur.path("code").asInt(-1);
            ajouter(resume, "code", erreur.path("code"));
            ajouter(resume, "sous-code", erreur.path("error_subcode"));
            ajouter(resume, "message", erreur.path("message"));
            ajouter(resume, "fbtrace_id", erreur.path("fbtrace_id"));
        }
        boolean reessayable = statut >= 500 || statut == 408 || statut == 429 || statut == 401 || statut == 403
                || CODES_TEMPORAIRES.contains(code) || CODES_ACCES.contains(code) || (code >= 200 && code <= 299);
        return new Resultat(false, reessayable, nettoyer(resume.toString()));
    }

    private static void ajouter(StringBuilder resume, String nom, JsonNode valeur) {
        if (!valeur.isMissingNode() && !valeur.isNull()) {
            resume.append(" · ").append(nom).append('=').append(valeur.asString());
        }
    }

    /** Masque e-mails, empreintes, numéros longs et le jeton, puis tronque. */
    String nettoyer(String texte) {
        String propre = texte;
        if (proprietes.jetonPresent()) {
            propre = propre.replace(proprietes.jetonAcces(), "[jeton]");
        }
        propre = EMAIL.matcher(propre).replaceAll("[e-mail]");
        propre = EMPREINTE.matcher(propre).replaceAll("[empreinte]");
        propre = NUMERO_LONG.matcher(propre).replaceAll("[numéro]");
        return propre.length() > RESUME_MAX ? propre.substring(0, RESUME_MAX) : propre;
    }
}
