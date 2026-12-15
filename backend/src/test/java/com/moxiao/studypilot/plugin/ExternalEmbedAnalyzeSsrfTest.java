package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.List;
import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExternalEmbedAnalyzeSsrfTest extends PluginApiTestSupport {
    @Test
    void rejectsMixedDnsAnswersBeforeSelectingAnAddress() throws Exception {
        InetAddress publicAddress = InetAddress.getByName("8.8.8.8");
        InetAddress blockedAddress = InetAddress.getByName("192.168.0.1");
        assertThat(ExternalEmbedAnalyzer.checkedAddress(new InetAddress[]{publicAddress})).isEqualTo(publicAddress);
        assertThatIllegalArgumentException().isThrownBy(() ->
                ExternalEmbedAnalyzer.checkedAddress(new InetAddress[]{publicAddress, blockedAddress}));
    }

    @Test
    void interpretsFrameHeadersAndExtractsTitle() {
        assertThat(ExternalEmbedAnalyzer.title("<html><title>Study &amp; Learn</title></html>"))
                .isEqualTo("Study & Learn");
        assertThat(ExternalEmbedAnalyzer.frameWarning(List.of(), List.of("SAMEORIGIN")))
                .contains("X-Frame-Options");
        assertThat(ExternalEmbedAnalyzer.frameWarning(List.of("default-src 'self'; frame-ancestors 'none'"), List.of()))
                .contains("frame-ancestors");
        assertThat(ExternalEmbedAnalyzer.frameWarning(List.of("frame-ancestors *"), List.of("DENY"))).isNull();
        assertThat(ExternalEmbedAnalyzer.frameWarning(List.of("frame-ancestors *, frame-ancestors 'self'"), List.of()))
                .contains("frame-ancestors");
    }

    @Test
    void rejectsNonHttpsAndPrivateDestinations() throws Exception {
        User owner = register();
        for (String url : List.of("http://example.com", "https://localhost", "https://127.0.0.1",
                "https://10.0.0.1", "https://172.16.0.1", "https://192.168.0.1", "https://169.254.169.254",
                "https://[::1]", "https://[fc00::1]", "https://[fe80::1]", "https://user@example.com")) {
            mvc.perform(post(API + "/analyze-embed").header("Authorization", owner.bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.createObjectNode().put("url", url).toString()))
                    .andExpect(status().isBadRequest());
        }
    }
}
