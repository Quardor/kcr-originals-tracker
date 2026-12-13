package ru.quard0r.kcrbackend.imports.parser;

import java.io.IOException;
import java.io.InputStream;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

final class XlsxWorkbookDateSystem {

    private XlsxWorkbookDateSystem() {}

    static boolean isDate1904(XSSFReader reader) throws IOException, InvalidFormatException {
        Date1904Handler handler = new Date1904Handler();
        try (InputStream stream = reader.getWorkbookData()) {
            XMLReader xmlReader = XMLHelper.newXMLReader();
            xmlReader.setContentHandler(handler);
            xmlReader.parse(new InputSource(stream));
        } catch (ParserConfigurationException | SAXException e) {
            throw new POIXMLException(e);
        }
        return handler.date1904;
    }

    private static final class Date1904Handler extends DefaultHandler {

        private boolean date1904;

        @Override
        public void startElement(String uri, String localName, String name, Attributes attributes) {
            if ("workbookPr".equals(localName) && attributes.getValue("date1904") != null) {
                String value = attributes.getValue("date1904");
                date1904 = "1".equals(value) || "true".equals(value);
            }
        }
    }
}
