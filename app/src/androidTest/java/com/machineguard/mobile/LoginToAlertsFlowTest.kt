package com.machineguard.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.machineguard.mobile.core.config.AppConfig
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TS12: prueba de interfaz del flujo de login a alertas, sobre la app real y un servidor simulado.
 *
 * Se ejecuta con el servidor simulado en el puerto 8089 del propio dispositivo:
 * `./gradlew connectedDebugAndroidTest -PapiBaseUrl=http://localhost:8089`
 */
@RunWith(AndroidJUnit4::class)
class LoginToAlertsFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Volatile
    private var loginStatus = 200
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    @Before
    fun setUp() {
        check(AppConfig.apiBaseUrl.contains("8089")) {
            "Ejecutar con -PapiBaseUrl=http://localhost:8089 para apuntar la app al servidor simulado"
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/auth/login") ->
                        if (loginStatus == 200) json(LOGIN) else MockResponse().setResponseCode(loginStatus)
                    path.endsWith("/users/me") -> json(USER)
                    path.endsWith("/environmental-monitoring/zones") -> json(ZONES)
                    path.endsWith("/measurements/latest") -> json("[]")
                    path.endsWith("/api/v1/alerts") -> json(ALERTS)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        // Cada prueba parte sin sesión guardada.
        ApplicationProvider.getApplicationContext<android.content.Context>().appContainer.sessionManager.signOut()
    }

    @Test
    fun loginLeadsToDashboardAndThenToAlerts() = launchApp {
        signIn("ana@example.com", "secreta-123")

        // Tras iniciar sesión se muestra el dashboard con las zonas del servidor.
        waitForText(ZONE_NAME)

        // La pestaña de alertas lista la alerta de esa zona, con su severidad.
        compose.onNodeWithText(str(R.string.nav_alerts)).performClick()
        waitForText(ZONE_NAME, substring = true)
        compose.onAllNodesWithText(str(R.string.alerts_severity, str(R.string.alerts_severity_high)))
            .fetchSemanticsNodes().let { assertTrue("Debe mostrarse la severidad Alta", it.isNotEmpty()) }
    }

    @Test
    fun wrongCredentialsStayOnLoginWithAnError() = launchApp {
        loginStatus = 401
        signIn("ana@example.com", "mala-clave")

        waitForText(str(R.string.iam_error_invalid_credentials))
        // Sigue en el login: el dashboard no se muestra.
        assertTrue(compose.onAllNodesWithText(ZONE_NAME).fetchSemanticsNodes().isEmpty())
    }

    /** Abre la app y la cierra al terminar, para que la siguiente prueba no vea la pantalla anterior. */
    private fun launchApp(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { block() }
    }

    private fun signIn(email: String, password: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(str(R.string.iam_email_label)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(str(R.string.iam_email_label)).performTextInput(email)
        compose.onNodeWithText(str(R.string.iam_password_label)).performTextInput(password)
        compose.onNode(hasText(str(R.string.iam_sign_in_button)) and hasClickAction()).performClick()
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = compose.onAllNodes(androidx.compose.ui.test.isRoot()).printToString()
            throw AssertionError("No apareció \"$text\". Peticiones: ${server.requestCount}. Pantalla:\n$tree", e)
        }
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    companion object {
        // Un solo servidor para toda la clase: el cliente HTTP de la app es único y reutiliza conexiones,
        // así que reiniciar el servidor entre pruebas lo dejaría apuntando a una conexión cerrada.
        private val server = MockWebServer()

        @JvmStatic
        @BeforeClass
        fun startServer() = server.start(8089)

        @JvmStatic
        @AfterClass
        fun stopServer() = server.shutdown()

        private const val ZONE_NAME = "Cámara fría 1"
        private const val USER = """{"id":"u-1","organizationId":"o-1","email":"ana@example.com","fullName":"Ana Torres","role":"ADMIN","status":"ACTIVE"}"""
        private const val LOGIN = """{"tokenType":"Bearer","accessToken":"A1","expiresIn":900,"refreshToken":"R1","user":$USER,
            "organization":{"id":"o-1","name":"Cadena de Frío SAC","subscriptionPlan":"PILOT"}}"""
        private const val ZONES = """[{"id":"z-1","organizationId":"o-1","name":"Cámara fría 1","description":"Lácteos","status":"ACTIVE",
            "environmentalCondition":"OUT_OF_RANGE","sensorsOnline":2,"sensorsOffline":0,"sensorsInactive":0,"points":[],"latestMeasurements":[]}]"""
        private const val ALERTS = """[{"id":"a-1","incidentId":"i-1","monitoringZoneId":"z-1","severity":"HIGH","status":"PENDING",
            "message":"TEMPERATURE fuera de rango","environmentalVariable":"TEMPERATURE","measuredValue":9.5,"minimumValue":2,
            "maximumValue":8,"raisedAt":"2026-11-29T15:00:00Z","historical":false}]"""
    }
}
