import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.restassured.response.Response;
import org.junit.jupiter.api.*;

import io.qameta.allure.restassured.AllureRestAssured;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static io.restassured.RestAssured.given;


public class TestApi {

    private final static String LOGIN = "LOGIN";
    private final static String ACTION = "ACTION";
    private final static String LOGOUT = "LOGOUT";
    private final static String TEST_SCENARIO = "Test scenario";

    WireMockServer wireMockServer;

    @BeforeEach
    public void setup() {
        wireMockServer = new WireMockServer(8888);
        wireMockServer.start();

        wireMockServer.stubFor(post(urlEqualTo("/auth"))
                .inScenario(TEST_SCENARIO)
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("Authorized")
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withHeader("Accept", equalTo("application/json"))
                .willReturn(ok().withHeader("Content-Type", "application/json")));
        // внешний сервер возвращает ошибку при повторном вызове
        wireMockServer.stubFor(post(urlEqualTo("/auth"))
                .inScenario(TEST_SCENARIO)
                .whenScenarioStateIs("Authorized")
                .willSetStateTo("Not authorized")
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withHeader("Accept", equalTo("application/json"))
                .willReturn(serverError().withHeader("Content-Type", "application/json")));

        wireMockServer.stubFor(post(urlEqualTo("/doAction"))
                .inScenario(TEST_SCENARIO)
                .whenScenarioStateIs("Authorized")
                .willSetStateTo("Done Action")
                .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                .withHeader("Accept", equalTo("application/json"))
                .willReturn(ok().withHeader("Content-Type", "application/json")));
    }

    @AfterEach
    public void teardown() {
        wireMockServer.stop();
    }

    private Response request(String token, String action) {
        return given()
                .filter(new AllureRestAssured())
                .contentType("application/x-www-form-urlencoded")
                .accept("application/json")
                .header("x-api-key", "qazWSXedc")
                .queryParam("token", token)
                .queryParam("action", action)
                .when()
                .post("http://localhost:8080/endpoint")
                .then()
                .extract().response();
    }

    private String generateToken() {
        List<String> list = List.of("A", "B", "C", "D", "F", "0", "1", "2", "3", "4",
                "5", "6", "7", "8", "9");
        StringBuilder stringBuilder = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            int index = (int) (Math.random() * 15);
            stringBuilder.append(list.get(index));
        }
        return stringBuilder.toString();
    }

    @Test
    @DisplayName("Login with token")
    public void loginTest() {
        String token = generateToken();
        Response response = request(token, LOGIN);
        Assertions.assertEquals(200, response.statusCode());
        Assertions.assertEquals("OK", response.jsonPath().getString("result"));
        // проверяем, что запрос отправляется на внешний сервер
        wireMockServer.verify(exactly(1), postRequestedFor(urlEqualTo("/auth")));
    }

    @Test
    @DisplayName("Check login if the external server returned error")
    public void loginErrorTest() {
        request(generateToken(), LOGIN);
        String token = generateToken();

        // Проверяем, что если внешний сервер возвращает ошибку при login, то токен не сохраняется во внутреннем хранилище
        Response resLogin = request(token, LOGIN);
        Assertions.assertEquals(500, resLogin.statusCode());
        Assertions.assertEquals("ERROR", resLogin.jsonPath().getString("result"));
        Assertions.assertEquals("Internal Server Error", resLogin.jsonPath().getString("message"));

        Response resAction = request(token, ACTION);
        Assertions.assertEquals(403, resAction.statusCode());
        Assertions.assertEquals("ERROR", resAction.jsonPath().getString("result"));
        Assertions.assertEquals("Token '" + token + "' not found", resAction.jsonPath().getString("message"));
    }

    @Test
    @DisplayName("Check login if token is empty")
    public void loginWithEmptyTokenTest() {
        String token = "";
        Response response = request(token, LOGIN);
        Assertions.assertEquals(400, response.statusCode());
        Assertions.assertEquals("ERROR", response.jsonPath().getString("result"));
        Assertions.assertEquals("token: должно соответствовать \"^[0-9A-F]{32}$\"",
                response.jsonPath().getString("message"));
    }

    @Test
    @DisplayName("Check login if token is invalid")
    public void loginWithInvalidTokenTest() {
        String token = "A1B2AC43D4F6789AB9CC5DFA15A6CDG@";
        Response response = request(token, LOGIN);
        Assertions.assertEquals(400, response.statusCode());
        Assertions.assertEquals("ERROR", response.jsonPath().getString("result"));
        Assertions.assertEquals("token: должно соответствовать \"^[0-9A-F]{32}$\"",
                response.jsonPath().getString("message"));
    }

    @Test
    @DisplayName("Action with login")
    public void actionWithLoginTest() {
        String token = generateToken();
        request(token, LOGIN);
        Response response = request(token, ACTION);
        Assertions.assertEquals(200, response.statusCode());
        Assertions.assertEquals("OK", response.jsonPath().getString("result"));
        wireMockServer.verify(exactly(1), postRequestedFor(urlEqualTo("/doAction")));
    }

    @Test
    @DisplayName("Action without login")
    public void actionWithoutLoginTest() {
        // Проверяем, что для токенов не прошедших LOGIN, возвращается ошибка и запрос не отправляется на внешний сервер
        String token = generateToken();
        Response response = request(token, ACTION);
        Assertions.assertEquals(403, response.statusCode());
        Assertions.assertEquals("ERROR", response.jsonPath().getString("result"));
        Assertions.assertEquals("Token '" + token + "' not found", response.jsonPath().getString("message"));
        wireMockServer.verify(exactly(0), postRequestedFor(urlEqualTo("/doAction")));
    }

    @Test
    @DisplayName("Check logout")
    public void logoutTest() {
        String token = generateToken();
        request(token, LOGIN);
        Response resLogout = request(token, LOGOUT);
        Assertions.assertEquals(200, resLogout.statusCode());
        // Проверяем, что токен был удален из внутреннего хранилища
        Response resAction = request(token, ACTION);
        Assertions.assertEquals(403, resAction.statusCode());
        Assertions.assertEquals("ERROR", resAction.jsonPath().getString("result"));
        Assertions.assertEquals("Token '" + token + "' not found",
                resAction.jsonPath().getString("message"));
        wireMockServer.verify(exactly(0), postRequestedFor(urlEqualTo("/doAction")));
    }

    @Test
    @DisplayName("Check logout without login")
    public void logoutWithoutLoginTest() {
        String token = generateToken();
        Response response = request(token, LOGOUT);
        Assertions.assertEquals(403, response.statusCode());
        Assertions.assertEquals("ERROR", response.jsonPath().getString("result"));
        Assertions.assertEquals("Token '" + token + "' not found", response.jsonPath().getString("message"));
    }
}
