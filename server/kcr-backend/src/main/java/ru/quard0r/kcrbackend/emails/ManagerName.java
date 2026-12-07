package ru.quard0r.kcrbackend.emails;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ManagerName
{

    private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

    private ManagerName()
    {
    }

    public static String firstAndPatronymic(String fullName)
    {
        if (fullName == null)
        {
            return null;
        }
        List<String> words = Arrays.stream(WHITESPACE.split(fullName))
                .filter(word -> !word.isBlank())
                .toList();
        if (words.isEmpty())
        {
            return null;
        }
        return switch (words.size())
        {
            case 1 -> words.get(0);
            case 2 -> patronymicLike(words.get(1))
                    ? words.get(0) + " " + words.get(1)
                    : words.get(1);
            default -> words.get(1) + " " + words.get(2);
        };
    }

    private static boolean patronymicLike(String word)
    {
        String lower = word.toLowerCase(Locale.ROOT);
        return lower.endsWith("ович") || lower.endsWith("евич") || lower.endsWith("ична")
                || lower.endsWith("овна") || lower.endsWith("евна") || lower.endsWith("ич");
    }
}
