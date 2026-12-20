package es.grupo18.urbanpulse.support;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import static org.assertj.core.api.Assertions.assertThat;

/** Una IT sin perfil o seleccionada por dos perfiles indica un fallo de clasificación. */
class IntegrationProfilesTest {
    @Test
    void everyIntegrationTestBelongsToExactlyOneProfile() throws Exception {
        var pom = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of("pom.xml").toFile());
        var profiles = pom.getElementsByTagName("profile");
        var selected = new ArrayList<String>();
        for (int i = 0; i < profiles.getLength(); i++) {
            var profile = (Element) profiles.item(i);
            String name = profile.getElementsByTagName("id").item(0).getTextContent();
            var includes = profile.getElementsByTagName("include");
            for (int j = 0; j < includes.getLength(); j++) {
                String file = includes.item(j).getTextContent().replace("**/", "");
                assertThat(name).isEqualTo(switch (file) {
                    case "NeonConnectivityIT.java" -> "neon-connectivity";
                    case "NeonAttachmentStorageIT.java" -> "neon-storage";
                    default -> "postgres-it";
                });
                selected.add(file);
            }
        }
        try (var files = Files.walk(Path.of("src/test/java"))) {
            List<String> all = files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith("IT.java")).toList();
            assertThat(selected).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(all);
        }
    }
}
