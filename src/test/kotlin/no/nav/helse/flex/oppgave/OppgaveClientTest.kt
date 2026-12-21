package no.nav.helse.flex.oppgave

import FellesTestOppsett
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import mockwebserver3.MockResponse
import no.nav.helse.flex.CORRELATION_ID
import no.nav.helse.flex.objectMapper
import no.nav.helse.flex.serialisertTilString
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import tools.jackson.module.kotlin.readValue
import java.util.*
import java.util.concurrent.TimeUnit

class OppgaveClientTest : FellesTestOppsett() {
    @Autowired
    private lateinit var oppgaveClient: OppgaveClient

    val oppgaveRequest =
        OppgaveRequest(
            journalpostId = "x",
            aktoerId = "1919191919191",
            orgnr = "99999999",
            tema = "SYK",
            oppgavetype = "SOK",
            frist = 1,
            beskrivelse = "Test",
            tildeltEnhetsnr = "1234",
        )

    @BeforeAll
    fun setUp() {
        MDC.put(CORRELATION_ID, UUID.randomUUID().toString())
    }

    @Test
    fun `Opprett oppgave uten feil`() {
        val request = oppgaveRequest.copy(journalpostId = "1")
        val oppgave = oppgaveClient.opprettOppgave(request)
        oppgave.tildeltEnhetsnr shouldBe request.tildeltEnhetsnr

        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }

    @Test
    fun `Opprett oppgave returnerer 400 med nedlagt enhet`() {
        val request = oppgaveRequest.copy(journalpostId = "2")
        oppgaveMockWebserver.enqueue(
            MockResponse(
                code = 400,
                body =
                    OppgaveErrorResponse(
                        UUID.randomUUID().toString(),
                        "NAVEnheten 'xxxx' har status: 'Nedlagt'",
                    ).serialisertTilString(),
            ),
        )
        val oppgave = oppgaveClient.opprettOppgave(request)
        oppgave.tildeltEnhetsnr shouldNotBe request.tildeltEnhetsnr
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }

    @Test
    fun `Opprett oppgave uten enhet når enheten ikke behandler oppgaver`() {
        val request = oppgaveRequest.copy(journalpostId = "7", tildeltEnhetsnr = "4448")
        val error =
            OppgaveErrorResponse(
                UUID.randomUUID().toString(),
                "Enheten '4448' behandler ikke oppgaver",
            )
        oppgaveMockWebserver.enqueue(MockResponse(code = 400, body = error.serialisertTilString()))

        oppgaveClient.opprettOppgave(request)

        val firstRequest = oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        val firstRequestBody = objectMapper.readValue<OppgaveRequest>(firstRequest.body!!.toByteArray())
        firstRequestBody.tildeltEnhetsnr shouldBe "4448"

        val retryRequest = oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        val retryRequestBody = objectMapper.readValue<OppgaveRequest>(retryRequest.body!!.toByteArray())
        retryRequestBody shouldBe firstRequestBody.copy(tildeltEnhetsnr = null)

        request.tildeltEnhetsnr shouldBe null
    }

    @Test
    fun `Opprett oppgave uten enhet når enheten ikke lenger er aktiv`() {
        val request = oppgaveRequest.copy(journalpostId = "10", tildeltEnhetsnr = "2101")
        oppgaveMockWebserver.enqueue(
            MockResponse(
                code = 400,
                body =
                    OppgaveErrorResponse(
                        UUID.randomUUID().toString(),
                        "Enheten '2101' er ikke lenger aktiv",
                    ).serialisertTilString(),
            ),
        )

        oppgaveClient.opprettOppgave(request)

        val firstRequest = oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        objectMapper.readValue<OppgaveRequest>(firstRequest.body!!.toByteArray()).tildeltEnhetsnr shouldBe "2101"

        val retryRequest = oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        objectMapper.readValue<OppgaveRequest>(retryRequest.body!!.toByteArray()).tildeltEnhetsnr shouldBe null
    }

    @Test
    fun `Feil ved nytt forsøk uten enhet kastes videre`() {
        val request = oppgaveRequest.copy(journalpostId = "8", tildeltEnhetsnr = "4448")
        oppgaveMockWebserver.enqueue(
            MockResponse(
                code = 400,
                body =
                    OppgaveErrorResponse(
                        UUID.randomUUID().toString(),
                        "Enheten '4448' behandler ikke oppgaver",
                    ).serialisertTilString(),
            ),
        )
        oppgaveMockWebserver.enqueue(MockResponse(code = 500))

        assertThrows<HttpServerErrorException> {
            oppgaveClient.opprettOppgave(request)
        }

        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        val retryRequest = oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        objectMapper.readValue<OppgaveRequest>(retryRequest.body!!.toByteArray()).tildeltEnhetsnr shouldBe null
        oppgaveMockWebserver.takeRequest(100, TimeUnit.MILLISECONDS) shouldBe null
    }

    @Test
    fun `Ukjent 400 feil kastes videre uten retry`() {
        val request = oppgaveRequest.copy(journalpostId = "9")
        oppgaveMockWebserver.enqueue(
            MockResponse(
                code = 400,
                body = OppgaveErrorResponse(UUID.randomUUID().toString(), "Ugyldig oppgavetype").serialisertTilString(),
            ),
        )

        assertThrows<HttpClientErrorException.BadRequest> {
            oppgaveClient.opprettOppgave(request)
        }

        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!
        oppgaveMockWebserver.takeRequest(100, TimeUnit.MILLISECONDS) shouldBe null
        request.tildeltEnhetsnr shouldBe "1234"
    }

    @Test
    fun `Opprett oppgave returnerer 400 med ugyldig orgnummer`() {
        val request = oppgaveRequest.copy(journalpostId = "3")
        oppgaveMockWebserver.enqueue(
            MockResponse(
                code = 400,
                body =
                    OppgaveErrorResponse(
                        UUID.randomUUID().toString(),
                        "Organisasjonsnummer er ugyldig",
                    ).serialisertTilString(),
            ),
        )
        oppgaveClient.opprettOppgave(request)
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }

    @Test
    fun `Opprett oppgave returnerer 400 med uleselig response, kaster da http exception`() {
        val request = oppgaveRequest.copy(journalpostId = "4")
        oppgaveMockWebserver.enqueue(
            MockResponse(code = 400, body = "Dette er en uleselig response"),
        )
        assertThrows<HttpClientErrorException> {
            oppgaveClient.opprettOppgave(request)
        }
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }

    @Test
    fun `Opprett oppgave returnerer 4xx`() {
        val request = oppgaveRequest.copy(journalpostId = "5")
        oppgaveMockWebserver.enqueue(MockResponse(code = 404))
        assertThrows<HttpClientErrorException> {
            oppgaveClient.opprettOppgave(request)
        }
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }

    @Test
    fun `Opprett oppgave returnerer 5xx`() {
        val request = oppgaveRequest.copy(journalpostId = "6")
        oppgaveMockWebserver.enqueue(MockResponse(code = 500))
        assertThrows<HttpServerErrorException> {
            oppgaveClient.opprettOppgave(request)
        }
        oppgaveMockWebserver.takeRequest(1, TimeUnit.SECONDS)!!.requestLine shouldBe "POST /api/v1/oppgaver HTTP/1.1"
    }
}
