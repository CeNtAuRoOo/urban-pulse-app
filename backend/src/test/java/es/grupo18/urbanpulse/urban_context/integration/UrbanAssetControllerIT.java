package es.grupo18.urbanpulse.urban_context.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import es.grupo18.urbanpulse.shared.mail.EmailSender;
import es.grupo18.urbanpulse.support.PageStatements;
import es.grupo18.urbanpulse.support.PostgisDePruebas;
import es.grupo18.urbanpulse.urban_context.model.UrbanAsset;
import es.grupo18.urbanpulse.urban_context.repository.UrbanAssetRepository;

/**
 * HTTP real, JWT, Flyway y Hibernate validate sobre PostGIS efímero; sin DDL sustitutivo.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(locations = "classpath:application-test.properties", properties = PageStatements.PROPERTY)
@Testcontainers
@DirtiesContext
class UrbanAssetControllerIT {
    @Container
    static final PostgreSQLContainer POSTGRES = PostgisDePruebas.nuevo();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    UrbanAssetRepository assets;
    @Autowired
    JwtEncoder encoder;
    @Autowired
    JsonMapper json;
    @Autowired
    Flyway flyway;
    @Value("${local.server.port}")
    int port;
    @MockitoBean
    EmailSender emailSender;
    private UUID actor;

    @BeforeEach
    void prepararCatalogoAislado() {
        jdbc.execute("truncate cartografia.contexto_urbano restart identity");
        actor = cuenta(null);
    }

    @Test
    void instalaV1RealSinSemillasYValidaPostgisUuidv7EIndices() throws Exception {
        assertThat(jdbc.queryForList("select version from flyway_schema_history where success order by installed_rank",
                String.class)).containsExactlyElementsOf(PostgisDePruebas.MIGRACIONES);
        assertThat(jdbc.queryForObject("select current_setting('server_version')", String.class)).startsWith("18.");
        assertThat(jdbc.queryForObject("select postgis_lib_version()", String.class)).startsWith("3.6");
        assertThat(jdbc.queryForObject("select uuidv7()", UUID.class).version()).isEqualTo(7);
        assertThat(jdbc.queryForObject("select Find_SRID('cartografia','contexto_urbano','geom')", Integer.class))
                .isEqualTo(25830);
        assertThat(jdbc.queryForList("select indexname from pg_indexes where schemaname='cartografia'", String.class))
                .contains("idx_contexto_urbano_geom", "idx_contexto_urbano_source_table");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
        var response = get("", token(actor));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("data").isEmpty()).isTrue();
    }

    @Test
    void persisteYLeeJtsMedianteJpaYConsultaRepositorioConSearchPathPublic() throws Exception {
        var point = new GeometryFactory(new PrecisionModel(), 25830).createPoint(new Coordinate(372000, 4065000));
        var entity = assets.saveAndFlush(
                UrbanAsset.create("sintetico", "Activo de prueba", null, null, "Dirección privada sintética", "000000",
                        "private@example.test", "https://example.test/private", point));
        var loaded = assets.findById(entity.getId()).orElseThrow();
        assertThat(loaded.getGeom().equalsExact(point)).isTrue();
        assertThat(loaded.getGeom().getSRID()).isEqualTo(25830);
        assertThat(jdbc.queryForObject("show search_path", String.class)).doesNotContain("cartografia");
        var origin = jdbc.queryForMap(
                "select ST_X(g) lon, ST_Y(g) lat from "
                        + "(select ST_Transform(geom,4326) g from cartografia.contexto_urbano where id=?) q",
                entity.getId());
        assertThat(assets.searchByProximity("sintetico", ((Number) origin.get("lon")).doubleValue(),
                ((Number) origin.get("lat")).doubleValue(), 1, 500)).extracting(row -> row.id())
                        .containsExactly(entity.getId());
        var response = get("?type=sintetico", token(actor));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        var item = json.readTree(response.body()).get("data").get(0);
        assertThat(item.size()).isEqualTo(10);
        assertThat(item.get("id").asLong()).isEqualTo(entity.getId());
        assertThat(item.get("geom").asString()).isEqualTo("POINT (372000 4065000)");
        for (String key : List.of("address", "phone", "email", "url"))
            assertThat(item.get(key).isNull()).isTrue();
        assertThat(response.body()).doesNotContain("private@example.test", "Dirección privada", "000000",
                "https://example.test/private");
    }

    @Test
    void distingueCatalogoCompletoYSeleccionCercanaEnAmbosLadosDelLimite() throws Exception {
        String spatial = "?latitude=36.7213&longitude=-4.4214&radiusMeters=1";
        String token = token(actor);
        for (int count : List.of(499, 500, 520)) {
            jdbc.execute("truncate cartografia.contexto_urbano restart identity");
            jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) "
                    + "select 'sintetico', ST_Transform(ST_SetSRID(ST_MakePoint(-4.4214,36.7213),4326),25830) "
                    + "from generate_series(1,?)", count);
            jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) "
                    + "values ('otro', ST_SetSRID(ST_MakePoint(0,0),25830))");
            var close = get(spatial, token);
            assertThat(close.statusCode()).as(close.body()).isEqualTo(200);
            var selection = json.readTree(close.body());
            assertThat(selection.get("hasMore").asBoolean()).isEqualTo(count > 500);
            assertThat(selection.has("pagination")).isFalse();
            var response = get("?type=sintetico&pageSize=500", token);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            var catalog = json.readTree(response.body());
            JsonNode rows = catalog.get("data");
            assertThat(rows.size()).isEqualTo(Math.min(500, count));
            assertThat(rows).isEqualTo(selection.get("data"));
            assertThat(json.readTree(get("?type=sintetico&pageSize=500", token).body()).get("data")).isEqualTo(rows);
            for (int i = 0; i < rows.size(); i++) assertThat(rows.get(i).get("id").asLong()).isEqualTo(i + 1);
            var cursor = catalog.get("pagination").get("nextCursor");
            assertThat(cursor.isNull()).isEqualTo(count <= 500);
            if (count > 500) {
                String continuation = "&cursor=" + cursor.asString();
                var last = json.readTree(get("?type=%20sintetico&pageSize=500" + continuation, token).body());
                assertThat(last.get("data").size()).isEqualTo(20);
                for (int i = 0; i < 20; i++) assertThat(last.get("data").get(i).get("id").asLong()).isEqualTo(501 + i);
                assertThat(last.get("pagination").get("nextCursor").isNull()).isTrue();
                for (String route : List.of(spatial, "?type=otro&pageSize=500", "?type=sintetico&pageSize=499")) {
                    assertThat(get(route + continuation, token).statusCode()).isEqualTo(400);
                }
                assertThat(get("?type=sintetico&pageSize=500" + continuation, token(cuenta(null))).statusCode()).isEqualTo(400);
            }
        }
        assertThat(json.readTree(get("", token).body()).get("data").size()).isEqualTo(20);
        assertThat(json.readTree(get("?type=otro", token).body()).get("data").size()).isOne();
        assertThat(json.readTree(get("?type=ausente", token).body()).get("data").size()).isZero();
        assertThat(json.readTree(get("?type=%27%20OR%201%3D1--", token).body()).get("data").size()).isZero();
    }

    @Test
    void centroFueraDelDominioDeProyeccionNoSeConfundeConSeleccionVacia() throws Exception {
        jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) values "
                + "('local', ST_Transform(ST_SetSRID(ST_MakePoint(-4.4214,36.7213),4326),25830))");
        String token = token(actor);
        for (int radius : List.of(1, 5000)) {
            for (double lon : List.of(86.99, 87.0, 87.01, -93.01, -93.0, -92.99)) {
                var response = get("?latitude=0&longitude=" + lon + "&radiusMeters=" + radius, token);
                assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
                assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("INVALID_PARAMETER");
            }
            for (String point : List.of("90&longitude=0", "-90&longitude=0", "0&longitude=180", "0&longitude=-180")) {
                var response = get("?latitude=" + point + "&radiusMeters=" + radius, token);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(json.readTree(response.body()).get("data").isEmpty()).isTrue();
            }
            var local = get("?latitude=36.7213&longitude=-4.4214&radiusMeters=" + radius, token);
            assertThat(json.readTree(local.body()).get("data").size()).isOne();
        }
    }

    @Test
    void proximidadUsaMetrosGeometriasCompletasYDistanciaAntesDelId() throws Exception {
        String center = "ST_Transform(ST_SetSRID(ST_MakePoint(-4.4214,36.7213),4326),25830)";
        for (double distance : new double[] { 100.01, 100, 20, 0 }) {
            jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) values ('sintetico',ST_Translate("
                    + center + ",?,0))", distance);
        }
        jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) values ('linea', "
                + "ST_MakeLine(ST_Translate(" + center + ",-1000,0),ST_Translate(" + center + ",1000,0)))");
        jdbc.update("insert into cartografia.contexto_urbano(source_table,geom) values ('poligono',ST_Buffer(" + center
                + ",10))");
        var rows = json.readTree(get("?latitude=36.7213&longitude=-4.4214&radiusMeters=100", token(actor)).body()).get("data");
        assertThat(rows.size()).isEqualTo(5);
        assertThat(rows.get(0).get("id").asLong()).isEqualTo(4);
        assertThat(rows.get(1).get("geom").asString()).startsWith("LINESTRING");
        assertThat(rows.get(2).get("geom").asString()).startsWith("POLYGON");
        assertThat(rows.get(3).get("id").asLong()).isEqualTo(3);
        assertThat(rows.get(4).get("id").asLong()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = { "latitude=NaN&longitude=0&radiusMeters=1", "latitude=Infinity&longitude=0&radiusMeters=1",
            "latitude=0&longitude=-Infinity&radiusMeters=1", "latitude=0&longitude=NaN&radiusMeters=1",
            "latitude=0&longitude=0&radiusMeters=NaN", "latitude=0&longitude=0&radiusMeters=Infinity",
            "latitude=91&longitude=0&radiusMeters=1", "latitude=0&longitude=181&radiusMeters=1",
            "latitude=0&longitude=0&radiusMeters=0", "latitude=0&longitude=0&radiusMeters=5001", "latitude=",
            "latitude=&longitude=&radiusMeters=", "radiusMeters=%20", "latitude=36", "longitude=-4&radiusMeters=100",
            "latitude=abc", "type=origen%00privado", "page=1", "pageSize=0", "pageSize=501", "pageSize=",
            "latitude=1&longitude=1&radiusMeters=1&pageSize=1", "type=A&type=A", "type=A&type=B" })
    void rechazaEntradasAdversariasConProblemDetail400(String query) throws Exception {
        var response = get("?" + query, token(actor));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(json.readTree(response.body()).get("status").asInt()).isEqualTo(400);
        assertThat(response.body()).doesNotContain("org.postgresql", "SELECT ", "cartografia");
    }

    @Test
    void admiteLimitesYTipoUnicodeSinInventarResultados() throws Exception {
        for (String query : List.of("?latitude=90&longitude=180&radiusMeters=5000",
                "?latitude=-90&longitude=-180&radiusMeters=1", "?type=%20%20", "?type=%C3%81rboles%20%F0%9F%8C%B3")) {
            assertThat(get(query, token(actor)).statusCode()).isEqualTo(200);
        }
        assertThat(get("?type=" + "x".repeat(65), token(actor)).statusCode()).isEqualTo(400);
    }

    @Test
    void exigeIdentidadVerificacionYVigenciaSinPrivilegiosMunicipales() throws Exception {
        assertThat(get("", null).statusCode()).isEqualTo(401);
        assertThat(get("", "Bearer invalido").statusCode()).isEqualTo(401);
        String token = token(actor);
        jdbc.update("update users set email_verified=false where id=?", actor);
        assertThat(get("", token).statusCode()).isEqualTo(403);
        jdbc.update("update users set email_verified=true, active=false where id=?", actor);
        assertThat(get("", token).statusCode()).isEqualTo(401);
        jdbc.update("update users set active=true, token_version=1 where id=?", actor);
        assertThat(get("", token).statusCode()).isEqualTo(401);
        for (String role : List.of("CITIZEN", "OPERATOR", "ADMIN")) {
            assertThat(get("", token(cuenta(role))).statusCode()).isEqualTo(200);
        }
        var unavailable = request("/api/v1/urban-assets/123", token(cuenta(null)));
        assertThat(unavailable.statusCode()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = { "NULL", "ST_GeomFromText('POINT EMPTY',25830)",
            "ST_GeomFromText('POLYGON ((0 0,2 2,2 0,0 2,0 0))',25830)", "ST_GeomFromText('POINT (NaN 0)',25830)",
            "ST_SetSRID(ST_MakePoint('Infinity'::float8,0),25830)", "ST_GeomFromText('POINT Z (0 0 1)',25830)",
            "ST_GeomFromText('POINT (0 0)',4326)" })
    void baseDeDatosRechazaGeometriasQueNoPuedePublicar(String expression) {
        assertThatThrownBy(() -> jdbc.update(
                "insert into cartografia.contexto_urbano(source_table,geom) values ('sintetico'," + expression + ")"))
                        .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(assets.count()).isZero();
    }

    @Test
    void exigeIdentidadPositivaYOrigenConsultableTambienEnInsercionesSql() {
        String sql = "insert into cartografia.contexto_urbano(id,source_table,geom) "
                + "values (?,?,ST_SetSRID(ST_MakePoint(0,0),25830))";
        assertThatThrownBy(() -> jdbc.update(sql, -1, "origen")).isInstanceOf(DataIntegrityViolationException.class);
        for (String origen : List.of("", " origen", " origen", "ori\ngen")) {
            assertThatThrownBy(() -> jdbc.update(sql, 1, origen)).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void compruebaPlanesEspacialesYConservaFuncionesNativasDeMapas() {
        jdbc.execute("insert into cartografia.contexto_urbano(source_table,geom) "
                + "select 'sintetico',ST_SetSRID(ST_MakePoint(g*100,4000000),25830) from generate_series(1,3000) g");
        jdbc.execute("analyze cartografia.contexto_urbano");
        var parameters = new NamedParameterJdbcTemplate(jdbc);
        var center = jdbc.queryForMap("""
                select st_x(g) as lon, st_y(g) as lat
                from (select st_transform(geom,4326) g from cartografia.contexto_urbano where id=10) p
                """);
        for (String source : new String[] { null, "sintetico", "otro" }) {
            var args = new MapSqlParameterSource(center).addValue("sourceTable", source)
                    .addValue("radius", 1.0).addValue("maxResults", 501);
            var plan = parameters.queryForObject("explain (analyze, buffers, format json) "
                    + UrbanAssetRepository.NEARBY, args, String.class);
            var root = json.readTree(plan).get(0).get("Plan");
            var rows = assets.searchByProximity(source, (Double) center.get("lon"), (Double) center.get("lat"), 1, 501);
            assertThat(root.get("Actual Rows").asInt()).isEqualTo(rows.size());
            if ("otro".equals(source)) assertThat(rows).isEmpty();
            else assertThat(rows).singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(10));
            System.out.printf("URBAN_PROXIMITY source=%s rows=%d blocks=%d spatial=%b%n", source, rows.size(),
                    root.get("Shared Hit Blocks").asInt(), plan.contains("idx_contexto_urbano_geom"));
        }
        assertThat(jdbc.queryForObject("select pg_typeof(map_xy_v1(36.7213,-4.4214))::text", String.class))
                .isEqualTo("point");
        assertThat(jdbc.queryForObject("select map_in_malaga_v1(36.7213,-4.4214)", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject(
                "select ST_Distance(ST_SetSRID(ST_MakePoint(0,0),25830),ST_SetSRID(ST_MakePoint(300,0),25830))",
                Double.class)).isEqualTo(300);
    }

    private UUID cuenta(String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users(id,display_name,email,password_hash,email_verified,created_at,updated_at) "
                + "values (?,'Cuenta sintética',?,repeat('x',60),true,now(),now())", id, id + "@example.test");
        jdbc.update("insert into user_roles values (?,'CITIZEN')", id);
        if (role != null && !role.equals("CITIZEN"))
            jdbc.update("insert into user_roles values (?,?)", id, role);
        return id;
    }

    private String token(UUID id) {
        Instant now = Instant.now();
        return "Bearer "
                + encoder
                        .encode(JwtEncoderParameters
                                .from(JwsHeader.with(MacAlgorithm.HS256).build(),
                                        JwtClaimsSet.builder().issuer("urbanpulse-tests").subject(id.toString())
                                                .issuedAt(now).expiresAt(now.plusSeconds(600)).claim("ver", 0).build()))
                        .getTokenValue();
    }

    private HttpResponse<String> get(String query, String token) throws Exception {
        return request("/api/v1/urban-assets" + query, token);
    }

    private HttpResponse<String> request(String path, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null)
            builder.header("Authorization", token);
        try (var client = HttpClient.newHttpClient()) {
            return client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void longGeometryAndContactsUseOnlyPublicColumns(
            @Autowired es.grupo18.urbanpulse.urban_context.mappers.UrbanAssetMapper mapper) throws Exception {
        jdbc.update("""
                insert into cartografia.contexto_urbano(source_table,name,category,description,address,phone,email,url,geom)
                select 'línea','Red de prueba','Vía','Ensayo',repeat('a',255),repeat('1',32),'privado@example.org',
                       repeat('b',512),line
                from generate_series(1,520)
                cross join (select ST_MakeLine(ST_Translate(
                    ST_Transform(ST_SetSRID(ST_MakePoint(-4.4214,36.7213),4326),25830),
                    i*0.012345678, cos(i*0.05)) order by i) line from generate_series(1,120) i) shape
                """);
        var statements = PageStatements.collect(() -> {
            assertThat(assets.searchBySourceTable(null, 0, 501)).hasSize(501);
            assertThat(assets.searchByProximity("línea", -4.4214, 36.7213, 10, 501)).hasSize(501);
        });
        assertThat(statements).hasSize(2).allSatisfy(sql -> assertThat(sql).contains("a.geom", "a.source_table",
                "a.description", "limit").doesNotContain("a.*", "phone", "address", "email", "url"));
        var rows = assets.searchBySourceTable(null, 0, 500);
        var original = assets.findById(rows.getFirst().id()).orElseThrow().getGeom();
        assertThat(original.getSRID()).isEqualTo(25830);
        assertThat(original.getNumPoints()).isEqualTo(120);
        var wkt = new org.locationtech.jts.io.WKTWriter(2).write(original);
        assertThat(mapper.toDTO(rows.getFirst()).geom()).isEqualTo(wkt);
        var stats = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long allocation = stats.getCurrentThreadAllocatedBytes(), cpu = stats.getCurrentThreadCpuTime();
        var result = rows.stream().map(mapper::toDTO).toList();
        cpu = stats.getCurrentThreadCpuTime() - cpu;
        allocation = stats.getCurrentThreadAllocatedBytes() - allocation;
        var response = get("?latitude=36.7213&longitude=-4.4214&radiusMeters=10", token(actor));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain("privado@example.org");
        var items = json.readTree(response.body()).get("data");
        assertThat(items.size()).isEqualTo(result.size());
        for (int i = 0; i < items.size(); i++) {
            var received = json.treeToValue(items.get(i), es.grupo18.urbanpulse.urban_context.dto.UrbanAssetDTO.class);
            assertThat(received).isEqualTo(result.get(i));
        }
        var sizes = jdbc.queryForMap("""
                select sum(pg_column_size(a)) as previous, sum(pg_column_size(
                    row(a.id,a.source_table,a.name,a.category,a.description,a.geom))) as projected
                from (select * from cartografia.contexto_urbano order by id limit 500) a
                """);
        System.out.printf("URBAN_PROJECTION db=%s http=%d cpuNs=%d allocated=%d%n", sizes,
                response.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length, cpu, allocation);
    }
}
