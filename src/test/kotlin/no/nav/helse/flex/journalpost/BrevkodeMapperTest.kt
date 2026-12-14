package no.nav.helse.flex.journalpost

import com.nhaarman.mockitokotlin2.mock
import com.nhaarman.mockitokotlin2.whenever
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import no.nav.helse.flex.felleskodeverk.KodeverkBrevkoder
import no.nav.helse.flex.felleskodeverk.KodeverkClient
import no.nav.helse.flex.objectMapper
import no.nav.helse.flex.serialisertTilString
import org.hamcrest.Matchers.matchesPattern
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestTemplate

@ExtendWith(OutputCaptureExtension::class)
class BrevkodeMapperTest {
    private val kodeverkClient =
        mock<KodeverkClient>().also {
            whenever(it.hentKrutkoder()).thenReturn(KodeverkBrevkoder(emptyList(), emptyMap()))
        }
    private val mapper = BrevkodeMapper(kodeverkClient)

    @Test
    fun `logger innsendingskanal fra SAF uten å sende den videre til DokArkiv`(output: CapturedOutput) {
        val restTemplate = RestTemplate()
        val safServer = MockRestServiceServer.bindTo(restTemplate).build()
        safServer
            .expect(requestTo("http://saf/graphql"))
            .andExpect(jsonPath("$.query", matchesPattern("(?s).*\\bkanal\\b.*")))
            .andRespond(
                withSuccess(
                    """{"data":{"journalpost":{
                        "journalpostId":"123","journalstatus":"MOTTATT","tema":"SYK","kanal":"ALTINN","dokumenter":[]
                    }}}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val journalpost = SafClient("http://saf", restTemplate).hentJournalpost("123")
        val mappetJournalpost = mapper.mapBrevkodeTilTemaOgType(journalpost)

        output.toString() shouldContain "Innsendingskanal: ALTINN."
        objectMapper.readTree(mappetJournalpost.serialisertTilString()).has("kanal") shouldBe false
        safServer.verify()
    }

    @Test
    fun `utelater innsendingskanal når SAF ikke oppgir kanal`(output: CapturedOutput) {
        val journalpost = Journalpost(journalpostId = "123", journalstatus = "MOTTATT", tema = "SYK", dokumenter = emptyList())

        mapper.mapBrevkodeTilTemaOgType(journalpost)

        output.toString() shouldContain "Mappet journalpost: 123"
        output.toString() shouldNotContain "Innsendingskanal:"
    }
}
