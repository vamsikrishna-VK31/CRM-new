package com.crmnew.reports;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReportFilesTest {
    private ReportService.Report report(){
        return new ReportService.Report("Sales","Recorded sales",
            List.of(new ReportService.Column("Name","text"),new ReportService.Column("Amount","currency")),
            List.of(List.of(" \t=1+2",new BigDecimal("-10.10")),List.of("A&B ಕನ್ನಡ",BigDecimal.ONE)),0,25,false,null,null);
    }

    @Test void csvNeutralizesFormulasWithoutRewritingSignedNumbers(){
        String encoded=new String(ReportFiles.encode(report(),ReportFiles.Format.CSV),StandardCharsets.UTF_8);
        assertTrue(encoded.contains("\"' \t=1+2\",\"-10.10\""));
        assertTrue(encoded.contains("A&B ಕನ್ನಡ"));
    }

    @Test void xlsxPreservesTypesAndDoesNotWriteFormulaNodes() throws Exception {
        byte[] encoded=ReportFiles.encode(report(),ReportFiles.Format.XLSX);
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(encoded))){
            var files=new HashMap<String,String>();
            for(var item=zip.getNextEntry();item!=null;item=zip.getNextEntry())
                files.put(item.getName(),new String(zip.readAllBytes(),StandardCharsets.UTF_8));
            assertEquals(5,files.size());
            String sheet=files.get("xl/worksheets/report.xml");
            assertTrue(sheet.contains("A&amp;B ಕನ್ನಡ"));
            assertTrue(sheet.contains("<v>-10.10</v>"));
            assertFalse(sheet.contains("<f>"));
        }
    }

    @Test void pdfHasHeaderAndCrossReferenceTable(){
        String encoded=new String(ReportFiles.encode(report(),ReportFiles.Format.PDF),StandardCharsets.ISO_8859_1);
        assertTrue(encoded.startsWith("%PDF-1.4"));
        assertTrue(encoded.contains("xref"));
        assertTrue(encoded.contains("/Count 1"));
        assertTrue(encoded.endsWith("%%EOF\n"));
    }
}
