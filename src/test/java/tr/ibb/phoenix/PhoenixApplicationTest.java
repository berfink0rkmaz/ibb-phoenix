package tr.ibb.phoenix;

import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

class PhoenixApplicationTest {

    @Test
    void contextLoads() {
        try (ConfigurableApplicationContext context =
                     org.springframework.boot.SpringApplication.run(
                             PhoenixApplication.class,
                             "--spring.main.web-application-type=none",
                             "--phoenix.decompiler=Vineflower")) {
            org.junit.jupiter.api.Assertions.assertTrue(context.isActive());
            org.junit.jupiter.api.Assertions.assertEquals(
                    "Vineflower",
                    context.getBean(tr.ibb.phoenix.decompile.DecompilerSelector.class)
                            .getSelectedDecompiler()
                            .getName());
        }
    }
}
