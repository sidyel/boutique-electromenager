package sn.boutique.marketing.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.marketing.depot.CodePromoDepot;
import sn.boutique.marketing.dto.CodePromoAdmin.CategorieCiblee;
import sn.boutique.marketing.dto.CodePromoAdmin.Detail;
import sn.boutique.marketing.dto.CodePromoAdmin.Ligne;
import sn.boutique.marketing.dto.CodePromoAdmin.Requete;
import sn.boutique.marketing.dto.CodePromoAdmin.Statistiques;
import sn.boutique.marketing.modele.CodePromo;
import sn.boutique.marketing.modele.TypeCodePromo;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Codes promo du back-office (6f-1) : création, période, plafonds, catégories ciblées, statistiques d'utilisation.
 * <p>
 * Un code déjà utilisé ne se supprime pas et ne change plus de nom : les commandes passées le citent. Il se désactive.
 * Les codes sont évalués à chaque panier : aucun cache public à vider.
 */
@Service
@RequiredArgsConstructor
public class CodePromoAdminService {

    private static final Pattern FORMAT_CODE = Pattern.compile("^[A-Z0-9_-]{3,40}$");

    public record Resultat(Detail detail, Map<String, Object> avant, Map<String, Object> apres) {
    }

    private final CodePromoDepot depot;
    private final CategorieDepot categorieDepot;
    private final JdbcClient jdbc;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public List<Ligne> lister() {
        Instant maintenant = horloge.instant();
        return depot.findAll().stream()
                .sorted((a, b) -> b.getDateCreation().compareTo(a.getDateCreation()))
                .map(c -> new Ligne(c.getId(), c.getCode(), c.getType(), c.getValeur(), c.getDateDebut(), c.getDateFin(),
                        c.getUtilisationsMax(), c.getNombreUtilisations(), c.isActif(), etat(c, maintenant)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Detail lire(Long id) {
        return detail(trouver(id));
    }

    @Transactional
    public Detail creer(Requete requete) {
        String code = CodePromo.normaliserCode(requete.code());
        verifier(requete, code);
        if (depot.findByCode(code).isPresent()) {
            throw new ConflitException("CODE_DEJA_UTILISE", "Le code « " + code + " » existe déjà.");
        }
        CodePromo c = new CodePromo(code, requete.type(), valeurEffective(requete));
        appliquer(c, requete);
        enregistrer(c);
        return detail(c);
    }

    @Transactional
    public Resultat modifier(Long id, Requete requete) {
        CodePromo c = trouver(id);
        if (requete.version() == null || requete.version() != c.getVersion()) {
            throw conflitConcurrent();
        }
        String code = CodePromo.normaliserCode(requete.code());
        verifier(requete, code);
        if (!code.equals(c.getCode())) {
            if (estUtilise(c)) {
                throw new RegleMetierException("CODE_UTILISE",
                        "Ce code a déjà servi : il ne peut plus changer de nom. Désactivez-le et créez-en un autre.");
            }
            if (depot.findByCode(code).isPresent()) {
                throw new ConflitException("CODE_DEJA_UTILISE", "Le code « " + code + " » existe déjà.");
            }
        }
        if (requete.utilisationsMax() != null && requete.utilisationsMax() < c.getNombreUtilisations()) {
            throw new RegleMetierException("PLAFOND_INFERIEUR_AUX_UTILISATIONS",
                    "Le plafond ne peut pas être inférieur aux " + c.getNombreUtilisations() + " utilisations déjà faites.");
        }
        Map<String, Object> avant = instantane(c);
        c.setCode(code);
        c.setType(requete.type());
        c.setValeur(valeurEffective(requete));
        appliquer(c, requete);
        enregistrer(c);
        Map<String, Object> apres = instantane(c);
        Map<String, Object> avantChange = new LinkedHashMap<>();
        Map<String, Object> apresChange = new LinkedHashMap<>();
        apres.forEach((cle, valeur) -> {
            if (!Objects.equals(avant.get(cle), valeur)) {
                avantChange.put(cle, avant.get(cle));
                apresChange.put(cle, valeur);
            }
        });
        return new Resultat(detail(c), avantChange, apresChange);
    }

    /** Suppression refusée (409) dès qu'une commande ou une utilisation cite le code : il se désactive. */
    @Transactional
    public Map<String, Object> supprimer(Long id) {
        CodePromo c = trouver(id);
        if (estUtilise(c)) {
            throw new ConflitException("CODE_UTILISE",
                    "Le code « " + c.getCode() + " » a déjà été utilisé : il ne peut pas être supprimé. Désactivez-le.");
        }
        Map<String, Object> resume = new LinkedHashMap<>();
        resume.put("code", c.getCode());
        resume.put("type", c.getType().name());
        resume.put("valeur", c.getValeur());
        depot.delete(c);
        depot.flush();
        return resume;
    }

    // ------------------------------------------------------------------------------------------------ aides

    private void verifier(Requete r, String code) {
        if (code == null || !FORMAT_CODE.matcher(code).matches()) {
            throw new RegleMetierException("CODE_INVALIDE",
                    "Le code doit faire 3 à 40 caractères : lettres, chiffres, tirets et tirets bas.");
        }
        if (r.type() == TypeCodePromo.POURCENTAGE && (r.valeur() < 1 || r.valeur() > 100)) {
            throw new RegleMetierException("VALEUR_INVALIDE", "Le pourcentage doit être compris entre 1 et 100.");
        }
        if (r.type() == TypeCodePromo.MONTANT_FIXE && r.valeur() < 1) {
            throw new RegleMetierException("VALEUR_INVALIDE", "Le montant de la réduction doit être positif.");
        }
        if (r.dateDebut() != null && r.dateFin() != null && !r.dateFin().isAfter(r.dateDebut())) {
            throw new RegleMetierException("PERIODE_INVALIDE", "La date de fin doit suivre la date de début.");
        }
        if (r.utilisationsMax() != null && r.utilisationsParClient() != null && r.utilisationsParClient() > r.utilisationsMax()) {
            throw new RegleMetierException("LIMITES_INCOHERENTES",
                    "Le nombre d'utilisations par client ne peut pas dépasser le nombre total d'utilisations.");
        }
    }

    private static long valeurEffective(Requete r) {
        return r.type() == TypeCodePromo.LIVRAISON_OFFERTE ? 0 : r.valeur();
    }

    private void appliquer(CodePromo c, Requete r) {
        c.setMontantMinimum(r.montantMinimum());
        c.setDateDebut(r.dateDebut());
        c.setDateFin(r.dateFin());
        c.setUtilisationsMax(r.utilisationsMax());
        c.setUtilisationsParClient(r.utilisationsParClient());
        c.setActif(r.actif());
        c.setAutorisePacks(Boolean.TRUE.equals(r.autorisePacks()));
        List<Long> ids = r.categorieIds() == null ? List.of() : r.categorieIds().stream().distinct().toList();
        List<Categorie> trouvees = categorieDepot.findAllById(ids);
        if (trouvees.size() != ids.size()) {
            throw new RegleMetierException("CATEGORIE_INCONNUE", "Une des catégories ciblées n'existe pas.");
        }
        if (!new HashSet<>(c.getCategoriesCiblees().stream().map(Categorie::getId).toList()).equals(new HashSet<>(ids))) {
            c.getCategoriesCiblees().clear();
            c.getCategoriesCiblees().addAll(trouvees);
        }
    }

    private boolean estUtilise(CodePromo c) {
        if (c.getNombreUtilisations() > 0) {
            return true;
        }
        Long commandes = jdbc.sql("select count(*) from commande where code_promo = :code").param("code", c.getCode())
                .query(Long.class).single();
        return commandes > 0;
    }

    private Detail detail(CodePromo c) {
        Statistiques stats = jdbc.sql("""
                        select count(*) as commandes, coalesce(sum(remise), 0) as remise, coalesce(sum(total), 0) as ca
                          from commande where code_promo = :code and statut <> 'ANNULEE'
                        """)
                .param("code", c.getCode())
                .query((rs, i) -> new Statistiques(rs.getLong("commandes"), rs.getLong("remise"), rs.getLong("ca"))).single();
        List<CategorieCiblee> categories = c.getCategoriesCiblees().stream()
                .map(k -> new CategorieCiblee(k.getId(), k.getNom()))
                .sorted((a, b) -> a.nom().compareToIgnoreCase(b.nom())).toList();
        return new Detail(c.getId(), c.getVersion(), c.getCode(), c.getType(), c.getValeur(), c.getMontantMinimum(),
                c.getDateDebut(), c.getDateFin(), c.getUtilisationsMax(), c.getUtilisationsParClient(),
                c.getNombreUtilisations(), c.isActif(), etat(c, horloge.instant()), categories, stats,
                c.isAutorisePacks());
    }

    static String etat(CodePromo c, Instant maintenant) {
        if (!c.isActif()) {
            return "INACTIF";
        }
        if (c.getDateDebut() != null && maintenant.isBefore(c.getDateDebut())) {
            return "PROGRAMME";
        }
        if (c.getDateFin() != null && !maintenant.isBefore(c.getDateFin())) {
            return "EXPIRE";
        }
        if (c.getUtilisationsMax() != null && c.getNombreUtilisations() >= c.getUtilisationsMax()) {
            return "EPUISE";
        }
        return "ACTIF";
    }

    private static Map<String, Object> instantane(CodePromo c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", c.getCode());
        m.put("type", c.getType().name());
        m.put("valeur", c.getValeur());
        m.put("montantMinimum", c.getMontantMinimum());
        m.put("dateDebut", c.getDateDebut() == null ? null : c.getDateDebut().toString());
        m.put("dateFin", c.getDateFin() == null ? null : c.getDateFin().toString());
        m.put("utilisationsMax", c.getUtilisationsMax());
        m.put("utilisationsParClient", c.getUtilisationsParClient());
        m.put("actif", c.isActif());
        m.put("autorisePacks", c.isAutorisePacks());
        m.put("categorieIds", c.getCategoriesCiblees().stream().map(Categorie::getId).sorted().toList());
        return m;
    }

    private CodePromo trouver(Long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Code promo", String.valueOf(id)));
    }

    private void enregistrer(CodePromo c) {
        try {
            depot.saveAndFlush(c);
        } catch (OptimisticLockingFailureException e) {
            throw conflitConcurrent();
        } catch (DataIntegrityViolationException e) {
            throw new ConflitException("CODE_DEJA_UTILISE", "Le code « " + c.getCode() + " » existe déjà.");
        }
    }

    private static ConflitException conflitConcurrent() {
        return new ConflitException("MODIFICATION_CONCURRENTE",
                "Ce code a été modifié entre-temps par quelqu'un d'autre : rechargez la page avant de réessayer.");
    }
}
