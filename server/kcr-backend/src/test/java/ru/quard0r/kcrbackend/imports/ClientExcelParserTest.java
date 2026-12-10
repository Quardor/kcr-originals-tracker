package ru.quard0r.kcrbackend.imports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.parser.ClientExcelParser;
import ru.quard0r.kcrbackend.imports.parser.ParseIssue;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;

class ClientExcelParserTest {

    private final ClientExcelParser parser = new ClientExcelParser();

    @Test
    void parsesRealExportLayoutWithCodesInHeaderlessColumn() throws IOException {
        ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(realExportWorkbook()));

        assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
        assertEquals(6, result.getCommands().size());

        ClientUpsertCommand first = result.getCommands().get(0);
        assertEquals("JXC41156", first.kcrCode());
        assertEquals(Boolean.TRUE, first.kcrActive());
        assertEquals(Boolean.FALSE, first.kcrBlocked());
        assertEquals("Иванов И.", first.manager());
        assertNull(first.inn());
        assertNull(first.organizationName());

        ClientUpsertCommand second = result.getCommands().get(1);
        assertEquals(Boolean.FALSE, second.kcrActive());
        assertEquals(Boolean.TRUE, second.kcrBlocked());

        assertNull(result.getCommands().get(2).kcrActive());
        assertNull(result.getCommands().get(2).kcrBlocked());
        assertEquals("JFM31276", result.getCommands().get(5).kcrCode());
    }

    @Test
    void parsesTemplateLayoutWithFullCard() throws IOException {
        ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(templateWorkbook()));

        assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
        assertEquals(1, result.getCommands().size());

        ClientUpsertCommand command = result.getCommands().get(0);
        assertEquals("SSO90976", command.kcrCode());
        assertEquals("7705401234", command.inn());
        assertEquals("770501001", command.kpp());
        assertEquals("ООО Ромашка", command.organizationName());
        assertEquals("л/с 42", command.internalId());
        assertEquals(Set.of(ClientType.VIP), command.clientTypes());
        assertEquals("Базовый", command.tariff());
        assertEquals("3 часа", command.ekbTravelTime());
        assertEquals(List.of("VIP", "Интегратор"), command.flags());
        assertEquals("Петрова П.", command.contactPerson());
        assertEquals("+7 900 000-00-00", command.contactPhone());
        assertEquals("mail@example.ru", command.contactEmail());
    }

    @Test
    void uppercasesKcrCode() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("sso90976");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty());
            assertEquals("SSO90976", result.getCommands().get(0).kcrCode());
        }
    }

    @Test
    void reportsDuplicateCodesWithRowNumbers() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            row(sheet, 2, "SSO90976");
            row(sheet, 3, "JXC41156");
            row(sheet, 4, "SSO90976");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().stream()
                    .noneMatch(command -> command.kcrCode().equals("SSO90976")));
            assertEquals(1, result.getCommands().size());
            assertEquals(2, result.getIssues().size());
            assertEquals(3, result.getIssues().get(0).row());
            assertEquals(5, result.getIssues().get(1).row());
            assertTrue(result.getIssues().get(0).message().contains("Duplicate KCR code"));
        }
    }

    @Test
    void reportsMissingAndMalformedCodes() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(7).setCellValue("ИНН");
            row(sheet, 2, "#N/A");
            row(sheet, 3, "не код");
            row(sheet, 4, "JXC41156");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertEquals(1, result.getCommands().size());
            assertEquals(2, result.getIssues().size());
            assertTrue(result.getIssues().get(0).message().contains("missing"));
            assertTrue(result.getIssues().get(1).message().contains("does not look like a KCR code"));
        }
    }

    @Test
    void validatesInnAndKpp() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(7).setCellValue("ИНН");
            header.createCell(8).setCellValue("КПП");

            Row badInn = sheet.createRow(2);
            badInn.createCell(1).setCellValue("JXC41156");
            badInn.createCell(7).setCellValue("12345");

            Row badKpp = sheet.createRow(3);
            badKpp.createCell(1).setCellValue("JFM31276");
            badKpp.createCell(8).setCellValue("7705");

            Row good = sheet.createRow(4);
            good.createCell(1).setCellValue("XBK76301");
            good.createCell(7).setCellValue(7705401234d);
            good.createCell(8).setCellValue("770501001");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertEquals(1, result.getCommands().size());
            assertEquals("7705401234", result.getCommands().get(0).inn());
            assertEquals(2, result.getIssues().size());
            assertTrue(result.getIssues().get(0).message().contains("INN"));
            assertTrue(result.getIssues().get(1).message().contains("KPP"));
        }
    }

    @Test
    void reportsUnknownClientTypeAndStatuses() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(9).setCellValue("Действует ли КЦР");
            header.createCell(10).setCellValue("Блокировка в сервисе");
            header.createCell(15).setCellValue("Тип клиента");

            Row badStatuses = sheet.createRow(2);
            badStatuses.createCell(1).setCellValue("JXC41156");
            badStatuses.createCell(9).setCellValue("вроде бы");
            badStatuses.createCell(10).setCellValue("наверное");

            Row badType = sheet.createRow(3);
            badType.createCell(1).setCellValue("JFM31276");
            badType.createCell(9).setCellValue("Не действующий");
            badType.createCell(10).setCellValue("нет");
            badType.createCell(15).setCellValue("Непонятный");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(3, result.getIssues().size());
            assertTrue(result.getIssues().get(0).message().contains("Unknown KCR status"));
            assertTrue(result.getIssues().get(1).message().contains("Unknown blockage value"));
            assertTrue(result.getIssues().get(2).message().contains("Unknown client type"));
            assertEquals(
                    Map.of("kcrActive", "вроде бы", "kcrBlocked", "наверное"),
                    result.getIssues().get(0).problemFields());
            assertEquals(
                    Map.of("kcrActive", "вроде бы", "kcrBlocked", "наверное"),
                    result.getIssues().get(1).problemFields());
            assertEquals(
                    Map.of("clientTypes", "Непонятный"),
                    result.getIssues().get(2).problemFields());
        }
    }

    @Test
    void parsesSeveralClientTypesSeparatedByCommaAndSemicolon() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Тип клиента");
            Row first = sheet.createRow(2);
            first.createCell(1).setCellValue("SSO90976");
            first.createCell(2).setCellValue("VIP, Тех. партнер");
            Row second = sheet.createRow(3);
            second.createCell(1).setCellValue("JFM31276");
            second.createCell(2).setCellValue("МПП; новичок");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty());
            assertEquals(2, result.getCommands().size());
            assertEquals(
                    Set.of(ClientType.VIP, ClientType.TECH_PARTNER),
                    result.getCommands().get(0).clientTypes());
            assertEquals(
                    Set.of(ClientType.WORKS_VIA_MP, ClientType.NEWCOMER),
                    result.getCommands().get(1).clientTypes());
        }
    }

    @Test
    void unknownTypePartRaisesIssueAndKnownPartsAreKept() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Тип клиента");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90976");
            data.createCell(2).setCellValue("VIP, Непонятный");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(1, result.getIssues().size());
            assertEquals(3, result.getIssues().get(0).row());
            assertTrue(result.getIssues().get(0).message().contains("Unknown client type 'Непонятный'"));
            assertEquals(
                    Map.of("clientTypes", "VIP, Непонятный"),
                    result.getIssues().get(0).problemFields());
            ClientUpsertCommand partial =
                    (ClientUpsertCommand) result.getIssues().get(0).partialCommand();
            assertEquals(Set.of(ClientType.VIP), partial.clientTypes());
        }
    }

    @Test
    void emptyTypeCellYieldsNoClientTypes() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Тип клиента");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90976");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty());
            assertEquals(Set.of(), result.getCommands().get(0).clientTypes());
        }
    }

    @Test
    void reportsMissingCodeColumnAndHeaderRow() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(2).setCellValue("Название");
            header.createCell(7).setCellValue("ИНН");
            header.createCell(8).setCellValue("КПП");
            Row data = sheet.createRow(2);
            data.createCell(2).setCellValue("ООО Ромашка");
            Sheet junk = workbook.createSheet("Мусор");
            junk.createRow(0).createCell(0).setCellValue("что-то");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            assertEquals("Все КЦР", result.getIssues().get(0).sheet());
            assertTrue(result.getIssues().get(0).message().contains("KCR code column not found"));
            assertEquals("Мусор", result.getIssues().get(1).sheet());
            assertTrue(result.getIssues().get(1).message().contains("Header row not found"));
        }
    }

    @Test
    void reportsInvalidCodesUnderAliasedCodeHeader() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            row(sheet, 2, "ABC-12");
            row(sheet, 3, "1234567");
            row(sheet, 4, "abc12");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(3, result.getIssues().size());
            assertTrue(result.getIssues().stream()
                    .noneMatch(issue -> issue.message().contains("KCR code column not found")));
            for (int i = 0; i < result.getIssues().size(); i++) {
                assertEquals("Код КЦР", result.getIssues().get(i).column());
                assertEquals(i + 3, result.getIssues().get(i).row());
                assertTrue(result.getIssues().get(i).message().startsWith("Value '"));
                assertTrue(result.getIssues().get(i).message().contains("does not look like a KCR code"));
            }
        }
    }

    @Test
    void reportsEmptyFile() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Пусто");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(1, result.getIssues().size());
            assertNull(result.getIssues().get(0).sheet());
            assertTrue(result.getIssues().get(0).message().contains("No data rows found"));
        }
    }

    @Test
    void parsesWorkStartDateFromExcelDateCell() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Дата начала работы");
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd.mm.yyyy"));
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90000");
            Cell dateCell = data.createCell(2);
            dateCell.setCellStyle(dateStyle);
            dateCell.setCellValue(LocalDate.of(2026, 4, 1));
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(1, result.getCommands().size());
            assertEquals(LocalDate.of(2026, 4, 1), result.getCommands().get(0).workStartDate());
        }
    }

    @Test
    void parsesWorkStartDateFromText() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Дата начала работы");
            String[] values = {"01.04.2026", "2026-04-01", "1.4.2026", "01/04/2026"};
            for (int i = 0; i < values.length; i++) {
                Row data = sheet.createRow(i + 2);
                data.createCell(1).setCellValue("SSO9000" + i);
                data.createCell(2).setCellValue(values[i]);
            }
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(4, result.getCommands().size());
            for (ClientUpsertCommand command : result.getCommands()) {
                assertEquals(LocalDate.of(2026, 4, 1), command.workStartDate());
            }
        }
    }

    @Test
    void workStartDateIsOptional() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Дата начала работы");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90000");
            data.createCell(2);
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(1, result.getCommands().size());
            assertNull(result.getCommands().get(0).workStartDate());
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90000");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(1, result.getCommands().size());
            assertNull(result.getCommands().get(0).workStartDate());
        }
    }

    @Test
    void rejectsInvalidWorkStartDate() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Дата начала работы");
            String[] values = {"31.02.2026", "начало 2026", "01.01.26"};
            for (int i = 0; i < values.length; i++) {
                Row data = sheet.createRow(i + 2);
                data.createCell(1).setCellValue("SSO9000" + i);
                data.createCell(2).setCellValue(values[i]);
            }
            Row numeric = sheet.createRow(5);
            numeric.createCell(1).setCellValue("SSO90004");
            numeric.createCell(2).setCellValue(2026);
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(4, result.getIssues().size());
            String[] rawDates = {"31.02.2026", "начало 2026", "01.01.26", "2026"};
            for (int i = 0; i < result.getIssues().size(); i++) {
                assertEquals("Дата начала работы", result.getIssues().get(i).column());
                assertTrue(result.getIssues().get(i).message().startsWith("Work start date '"));
                assertEquals(
                        Map.of("workStartDate", rawDates[i]),
                        result.getIssues().get(i).problemFields());
            }
        }
    }

    @Test
    void recognizesWorkStartDateHeaderAliases() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet first = workbook.createSheet("Все КЦР");
            Row firstHeader = first.createRow(1);
            firstHeader.createCell(1).setCellValue("Код КЦР");
            firstHeader.createCell(2).setCellValue("Дата начала работы с КЦР");
            Row firstData = first.createRow(2);
            firstData.createCell(1).setCellValue("SSO90000");
            firstData.createCell(2).setCellValue("01.04.2026");
            Sheet second = workbook.createSheet("Все КЦР 2");
            Row secondHeader = second.createRow(1);
            secondHeader.createCell(1).setCellValue("Код КЦР");
            secondHeader.createCell(2).setCellValue("Дата начала сотрудничества");
            Row secondData = second.createRow(2);
            secondData.createCell(1).setCellValue("JFM31276");
            secondData.createCell(2).setCellValue("2026-04-01");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(2, result.getCommands().size());
            assertEquals(LocalDate.of(2026, 4, 1), result.getCommands().get(0).workStartDate());
            assertEquals(LocalDate.of(2026, 4, 1), result.getCommands().get(1).workStartDate());
        }
    }

    @Test
    void keepsRowValuesInIssueWhenCodeIsInvalid() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(9).setCellValue("ФИО менеджера");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("AB-12345");
            data.createCell(2).setCellValue("ООО Ромашка");
            data.createCell(3).setCellValue("7705401234");
            data.createCell(9).setCellValue("Иванов И.");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(1, result.getIssues().size());
            ClientUpsertCommand partial =
                    (ClientUpsertCommand) result.getIssues().get(0).partialCommand();
            assertNull(partial.kcrCode());
            assertEquals("ООО Ромашка", partial.organizationName());
            assertEquals("7705401234", partial.inn());
            assertEquals("Иванов И.", partial.manager());
            assertEquals(
                    Map.of("kcrCode", "AB-12345"), result.getIssues().get(0).problemFields());
        }
    }

    @Test
    void keepsRowValuesInIssueWhenInnIsInvalid() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(4).setCellValue("КПП");
            header.createCell(9).setCellValue("ФИО менеджера");
            Row badInn = sheet.createRow(2);
            badInn.createCell(1).setCellValue("sso90976");
            badInn.createCell(2).setCellValue("ООО Ромашка");
            badInn.createCell(3).setCellValue("123");
            badInn.createCell(9).setCellValue("Иванов И.");
            Row badKpp = sheet.createRow(3);
            badKpp.createCell(1).setCellValue("JXC41156");
            badKpp.createCell(2).setCellValue("ООО Берёза");
            badKpp.createCell(4).setCellValue("7705");
            badKpp.createCell(9).setCellValue("Петров П.");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            ClientUpsertCommand innPartial =
                    (ClientUpsertCommand) result.getIssues().get(0).partialCommand();
            assertEquals("SSO90976", innPartial.kcrCode());
            assertNull(innPartial.inn());
            assertEquals("ООО Ромашка", innPartial.organizationName());
            assertEquals("Иванов И.", innPartial.manager());
            ClientUpsertCommand kppPartial =
                    (ClientUpsertCommand) result.getIssues().get(1).partialCommand();
            assertEquals("JXC41156", kppPartial.kcrCode());
            assertNull(kppPartial.kpp());
            assertEquals("ООО Берёза", kppPartial.organizationName());
            assertEquals("Петров П.", kppPartial.manager());
            assertEquals(Map.of("inn", "123"), result.getIssues().get(0).problemFields());
            assertEquals(Map.of("kpp", "7705"), result.getIssues().get(1).problemFields());
        }
    }

    @Test
    void duplicateCodeIssuesCarryFullCommands() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            row(sheet, 2, "SSO90976");
            row(sheet, 3, "SSO90976");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            for (ParseIssue issue : result.getIssues()) {
                ClientUpsertCommand partial = (ClientUpsertCommand) issue.partialCommand();
                assertEquals("SSO90976", partial.kcrCode());
                assertEquals(Map.of("kcrCode", "SSO90976"), issue.problemFields());
            }
        }
    }

    @Test
    void sheetLevelIssuesCarryNoCommand() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Пусто");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(1, result.getIssues().size());
            assertNull(result.getIssues().get(0).partialCommand());
            assertNull(result.getIssues().get(0).problemFields());
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(2).setCellValue("Название");
            header.createCell(7).setCellValue("ИНН");
            Row data = sheet.createRow(2);
            data.createCell(2).setCellValue("ООО Ромашка");
            Sheet junk = workbook.createSheet("Мусор");
            junk.createRow(0).createCell(0).setCellValue("что-то");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            assertNull(result.getIssues().get(0).partialCommand());
            assertNull(result.getIssues().get(0).problemFields());
            assertNull(result.getIssues().get(1).partialCommand());
            assertNull(result.getIssues().get(1).problemFields());
        }
    }

    @Test
    void listsEveryRejectedFieldOfTheRow() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(4).setCellValue("КПП");
            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("JXC41156");
            data.createCell(3).setCellValue("12ab");
            data.createCell(4).setCellValue("7705");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            for (ParseIssue issue : result.getIssues()) {
                assertEquals(Map.of("inn", "12ab", "kpp", "7705"), issue.problemFields());
            }
        }
    }

    @Test
    void reportsMissingCodeWithEmptyValue() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(3).setCellValue("ИНН");
            Row missingCode = sheet.createRow(2);
            missingCode.createCell(1);
            missingCode.createCell(2).setCellValue("ООО Ромашка");
            missingCode.createCell(3).setCellValue("7705401234");
            Row located = sheet.createRow(3);
            located.createCell(1).setCellValue("JXC41156");
            workbook.write(out);

            ParseResult<ClientUpsertCommand> result = parser.parse(new ByteArrayInputStream(out.toByteArray()));

            assertEquals(1, result.getIssues().size());
            assertEquals("KCR code is missing", result.getIssues().get(0).message());
            assertEquals(Map.of("kcrCode", ""), result.getIssues().get(0).problemFields());
            assertEquals(1, result.getCommands().size());
        }
    }

    private byte[] realExportWorkbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            sheet.createRow(0);
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(9).setCellValue("Действует ли КЦР");
            header.createCell(10).setCellValue("Блокировка в сервисе");
            header.createCell(11).setCellValue("ФИО менеджера");

            row(sheet, 2, "JXC41156", "Дейсвующий", "нет", "Иванов И.");
            row(sheet, 3, "XBK76301", "Не действующий", "да", null);
            row(sheet, 4, "SSO90976", null, null, null);
            row(sheet, 5, "DEP62740", "Действующий", "нет", null);
            row(sheet, 6, "BTT76330", "Дейсвующий", "да", null);
            row(sheet, 7, "jfm31276", "Не действующий", "нет", null);
            sheet.createRow(8);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] templateWorkbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Все КЦР");
            Row header = sheet.createRow(1);
            header.createCell(1).setCellValue("Код КЦР");
            header.createCell(2).setCellValue("Название");
            header.createCell(3).setCellValue("ИНН");
            header.createCell(4).setCellValue("КПП");
            header.createCell(5).setCellValue("Внутренний ID / лицевой счет");
            header.createCell(6).setCellValue("Тип клиента");
            header.createCell(7).setCellValue("Тариф");
            header.createCell(8).setCellValue("Время от Екатеринбурга");
            header.createCell(9).setCellValue("ФИО менеджера");
            header.createCell(10).setCellValue("Спец. признаки");
            header.createCell(11).setCellValue("Контактное лицо");
            header.createCell(12).setCellValue("Контактный телефон");
            header.createCell(13).setCellValue("Email");

            Row data = sheet.createRow(2);
            data.createCell(1).setCellValue("SSO90976");
            data.createCell(2).setCellValue("ООО Ромашка");
            data.createCell(3).setCellValue("7705401234");
            data.createCell(4).setCellValue("770501001");
            data.createCell(5).setCellValue("л/с 42");
            data.createCell(6).setCellValue("VIP");
            data.createCell(7).setCellValue("Базовый");
            data.createCell(8).setCellValue("3 часа");
            data.createCell(9).setCellValue("Иванов И.");
            data.createCell(10).setCellValue("VIP, Интегратор");
            data.createCell(11).setCellValue("Петрова П.");
            data.createCell(12).setCellValue("+7 900 000-00-00");
            data.createCell(13).setCellValue("mail@example.ru");
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private void row(Sheet sheet, int rowIndex, String code, String active, String blocked, String manager) {
        Row row = sheet.createRow(rowIndex);
        row.createCell(0).setCellValue(code);
        if (active != null) {
            row.createCell(9).setCellValue(active);
        }
        if (blocked != null) {
            row.createCell(10).setCellValue(blocked);
        }
        if (manager != null) {
            row.createCell(11).setCellValue(manager);
        }
    }

    private void row(Sheet sheet, int rowIndex, String code) {
        sheet.createRow(rowIndex).createCell(1).setCellValue(code);
    }
}
