package ru.quard0r.kcrbackend.emails;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class LetterIntegrityValidator
{

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[A-Za-z0-9]+\\}\\}");

    public boolean isIntact(String templateText, String filledText)
    {
        if (filledText == null || filledText.contains("{{"))
        {
            return false;
        }
        String normalizedFilled = normalize(filledText);
        int cursor = 0;
        for (String segment : PLACEHOLDER.split(templateText, -1))
        {
            String literal = normalize(segment);
            if (literal.isEmpty())
            {
                continue;
            }
            int index = normalizedFilled.indexOf(literal, cursor);
            if (index < 0)
            {
                return false;
            }
            cursor = index + literal.length();
        }
        return true;
    }

    private static String normalize(String text)
    {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }
}
