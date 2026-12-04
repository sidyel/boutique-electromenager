package sn.boutique.commande;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** Par défaut (FLUX_ACTIFS faux), aucune donnée du catalogue n'est publiée par les flux. */
class FluxProduitsInactifsTest extends CommandeTestBase {

    @Test
    void lesFluxRepondent404ParDefaut() throws Exception {
        for (String nom : new String[] {"google-merchant.xml", "meta-catalogue.xml"}) {
            mockMvc.perform(get("/flux/" + nom)).andExpect(status().isNotFound())
                    .andExpect(header().string("X-Robots-Tag", "noindex"));
        }
        mockMvc.perform(get("/flux/autre.xml")).andExpect(status().isUnauthorized());
    }
}
