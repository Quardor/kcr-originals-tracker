package ru.quard0r.kcrbackend.clients.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class EmailNormalizationTest {

    @Test
    void clientCreateRequestNormalizesContactEmail() {
        assertEquals(
                "contact@mail.com",
                new ClientCreateRequest(
                                "ABC12345",
                                "123456789012",
                                null,
                                "Organization",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                " contact@mail.com ",
                                null)
                        .contactEmail());
        assertNull(new ClientCreateRequest(
                        "ABC12345",
                        "123456789012",
                        null,
                        "Organization",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "   ",
                        null)
                .contactEmail());
        assertNull(new ClientCreateRequest(
                        "ABC12345",
                        "123456789012",
                        null,
                        "Organization",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null)
                .contactEmail());
    }

    @Test
    void clientUpdateRequestNormalizesContactEmail() {
        assertEquals(
                "contact@mail.com",
                new ClientUpdateRequest(
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                " contact@mail.com ",
                                null)
                        .contactEmail());
        assertNull(new ClientUpdateRequest(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, "   ", null)
                .contactEmail());
    }
}
