package sn.boutique.authentification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Random;

import org.junit.jupiter.api.Test;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;

/** IPv6 : le verrouillage et les limites suivent le préfixe /64, pas l'adresse. */
class LimitationIpv6Test extends AuthentificationTestBase {

    private final String prefixe = "2001:db8:%x:%x:".formatted(new Random().nextInt(0xffff), new Random().nextInt(0xffff));

    @Test
    void changerDAdresseDansSonPrefixeNeContournePasLeVerrouillage() throws Exception {
        String email = emailUnique();
        Utilisateur compte = new Utilisateur(email, encodeur.encode(MOT_DE_PASSE), "Awa", "Diop");
        compte.setRole(Role.CLIENT);
        utilisateurDepot.save(compte);

        for (int i = 1; i <= 5; i++) {
            ipClient = prefixe + ":" + i;
            connecter(email, "Faux-mot-de-passe-" + i).andExpect(status().isUnauthorized());
        }
        ipClient = prefixe + "aaaa:bbbb:cccc:dddd";
        connecter(email, MOT_DE_PASSE).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select count(*) from echec_connexion e join utilisateur u on u.email = ? "
                + "where e.empreinte_email = encode(sha256(convert_to(u.email, 'UTF8')), 'hex')", Integer.class, email))
                .as("une seule ligne pour tout le préfixe").isEqualTo(1);

        // Un autre préfixe (donc un autre abonné) n'est pas touché
        ipClient = "2001:db8:ffff:ffff::1";
        connecter(email, MOT_DE_PASSE).andExpect(status().isOk());
    }
}
