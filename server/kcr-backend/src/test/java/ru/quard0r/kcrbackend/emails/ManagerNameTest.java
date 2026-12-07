package ru.quard0r.kcrbackend.emails;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ManagerNameTest
{

    @Test
    void threeWords_returnsSecondAndThird()
    {
        assertEquals("Иван Иванович", ManagerName.firstAndPatronymic("Иванов Иван Иванович"));
        assertEquals("Анна Сергеевна", ManagerName.firstAndPatronymic("Иванова Анна Сергеевна"));
        assertEquals("Владимир Ильич", ManagerName.firstAndPatronymic("Ленин Владимир Ильич"));
    }

    @Test
    void twoWords_patronymicLikeSecondKeepsBoth()
    {
        assertEquals("Иван Иванович", ManagerName.firstAndPatronymic("Иван Иванович"));
        assertEquals("Анна Ильинична", ManagerName.firstAndPatronymic("Анна Ильинична"));
    }

    @Test
    void twoWords_plainSecondIsFirstName()
    {
        assertEquals("Иван", ManagerName.firstAndPatronymic("Иванов Иван"));
        assertEquals("Анна", ManagerName.firstAndPatronymic("Иванова Анна"));
    }

    @Test
    void singleWord_returnsItself()
    {
        assertEquals("Иван", ManagerName.firstAndPatronymic("Иван"));
    }

    @Test
    void upperCase_keptVerbatim()
    {
        assertEquals("ИВАН ИВАНОВИЧ", ManagerName.firstAndPatronymic("ИВАН ИВАНОВИЧ"));
    }

    @Test
    void blank_returnsNull()
    {
        assertNull(ManagerName.firstAndPatronymic(null));
        assertNull(ManagerName.firstAndPatronymic(""));
        assertNull(ManagerName.firstAndPatronymic("   "));
        assertNull(ManagerName.firstAndPatronymic("\u00A0"));
    }

    @Test
    void extraWhitespace_collapsedIncludingNonBreakingSpaces()
    {
        assertEquals("Иван Иванович", ManagerName.firstAndPatronymic("Иванов   Иван  Иванович"));
        assertEquals("Иван Иванович", ManagerName.firstAndPatronymic("Иванов\u00A0Иван\u00A0Иванович"));
    }
}
