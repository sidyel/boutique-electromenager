package sn.boutique.noyau.erreur;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** Une clé étrangère vers une variante supprimée entre-temps devient un 409 clair, jamais une erreur 500. */
class VarianteDisparueTest {

    private static DataIntegrityViolationException violation(String message, String etat) {
        return new DataIntegrityViolationException("écriture refusée", new SQLException(message, etat));
    }

    @Test
    void uneLigneQuiVisaitUneVarianteSupprimeeEstReconnue() {
        assertThat(GestionnaireGlobalErreurs.versVarianteDisparue(violation(
                "ERROR: insert or update on table \"ligne_devis\" violates foreign key constraint \"ligne_devis_variante_id_fkey\"",
                "23503"))).isTrue();
        assertThat(GestionnaireGlobalErreurs.versVarianteDisparue(violation(
                "ERREUR: une instruction insert ou update sur la table « element_pack » viole la contrainte de clé étrangère "
                        + "« element_pack_variante_id_fkey »", "23503"))).isTrue();
    }

    @Test
    void lesAutresViolationsRestentDesErreursInattendues() {
        // Suppression de la variante elle-même bloquée par une commande : ce n'est pas « l'article a disparu »
        assertThat(GestionnaireGlobalErreurs.versVarianteDisparue(violation(
                "ERROR: update or delete on table \"variante_produit\" violates foreign key constraint "
                        + "\"fk_ligne_commande_variante\" on table \"ligne_commande\"", "23503"))).isFalse();
        assertThat(GestionnaireGlobalErreurs.versVarianteDisparue(violation(
                "ERROR: insert or update on table \"commande\" violates foreign key constraint \"commande_zone_id_fkey\"",
                "23503"))).isFalse();
        assertThat(GestionnaireGlobalErreurs.versVarianteDisparue(violation(
                "ERROR: duplicate key value violates unique constraint \"uk_ligne_panier_variante\"", "23505"))).isFalse();
    }
}
