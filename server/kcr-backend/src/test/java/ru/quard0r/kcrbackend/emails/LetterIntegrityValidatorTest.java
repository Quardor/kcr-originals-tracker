package ru.quard0r.kcrbackend.emails;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LetterIntegrityValidatorTest
{

    private final LetterIntegrityValidator validator = new LetterIntegrityValidator();

    @Test
    void passesWhenSegmentsPresentInOriginalOrder()
    {
        assertTrue(validator.isIntact("a {{x}} b {{y}} c", "a X b Y c"));
    }

    @Test
    void failsWhenLiteralSegmentsOutOfOrder()
    {
        assertFalse(validator.isIntact("AA {{x}} BB {{y}}", "BB X AA Y"));
    }

    @Test
    void failsWhenLiteralSegmentEdited()
    {
        assertFalse(validator.isIntact("a {{x}} b c", "a X b d"));
    }

    @Test
    void failsWhenMissingTrailingSegment()
    {
        assertFalse(validator.isIntact("a {{x}} b c", "a X b"));
    }

    @Test
    void failsWhenFilledKeepsPlaceholder()
    {
        assertFalse(validator.isIntact("a {{x}} b", "a {{x}} b"));
    }

    @Test
    void failsWhenFilledKeepsUnclosedPlaceholder()
    {
        assertFalse(validator.isIntact("a {{x}} b", "a {{x b"));
    }

    @Test
    void toleratesWhitespaceCollapse()
    {
        assertTrue(validator.isIntact("Добрый день,\n {{x}}  до  свидания", "Добрый день, X до свидания"));
    }

    @Test
    void toleratesLeadingAndTrailingWhitespace()
    {
        assertTrue(validator.isIntact("a {{x}} b", "  a X b\n"));
    }

    @Test
    void failsWhenFilledIsNull()
    {
        assertFalse(validator.isIntact("a {{x}} b", null));
    }

    @Test
    void passesWhenTemplateHasNoPlaceholders()
    {
        assertTrue(validator.isIntact("literal text", "literal text"));
    }
}
