package com.crmnew.reports;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public final class ReportFiles {
    enum Format {
        CSV("text/csv;charset=UTF-8"),
        XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        PDF("application/pdf");
        final String contentType;
        Format(String type){contentType=type;}
    }

    private static final Charset WIN = Charset.forName("windows-1252");
    private ReportFiles(){}
    static byte[] encode(ReportService.Report report, Format format) {
        return switch(format) {
            case CSV -> csv(report);
            case XLSX -> xlsx(report);
            case PDF -> pdf(report);
        };
    }

    private static String text(Object item){return item==null?"":item.toString();}
    private static List<String> labels(ReportService.Report r) {return r.columns().stream().map(ReportService.Column::label).toList();}
    private static String csvCell(Object item) {
        String s=text(item);
        int first=s.codePoints().dropWhile(cp->Character.isWhitespace(cp)||Character.isSpaceChar(cp)
            ||Character.getType(cp)==Character.FORMAT).findFirst().orElse(-1);
        if(!(item instanceof Number) && (!s.isEmpty() && "\t\r\n".indexOf(s.charAt(0))>=0
            || first>=0 && "=+-@＝＋－＠".indexOf(first)>=0)) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }
    private static void csvRow(StringBuilder out,List<?> row){
        out.append(String.join(",",row.stream().map(ReportFiles::csvCell).toList())).append("\r\n");
    }
    private static byte[] csv(ReportService.Report r) {
        StringBuilder out=new StringBuilder("\ufeff");
        csvRow(out,labels(r));
        for(List<?> row:r.rows()) csvRow(out,row);
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static final String CONTENT_TYPES="""
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/report.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>
        """;
    private static final String ROOT_RELS="""
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>
        """;
    private static final String WORKBOOK="""
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Report" sheetId="1" r:id="rId1"/></sheets></workbook>
        """;
    private static final String BOOK_RELS="""
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/report.xml"/></Relationships>
        """;
    private static String xml(String s) {
        StringBuilder out=new StringBuilder();
        s.codePoints().filter(cp->cp==9||cp==10||cp==13||(cp>=32&&cp<=0xd7ff)||(cp>=0xe000&&cp<=0xfffd)||(cp>=0x10000&&cp<=0x10ffff)).forEach(cp->{
            switch(cp){case '&'->out.append("&amp;");case '<'->out.append("&lt;");case '>'->out.append("&gt;");default->out.appendCodePoint(cp);}
        });
        return out.toString();
    }
    private static void xlsxRow(StringBuilder sheet,List<?> row,int n) {
        sheet.append("<row r=\"").append(n).append("\">");
        for(int i=0;i<row.size();i++){
            Object value=row.get(i);
            if(value==null) continue;
            sheet.append("<c r=\"").append((char)('A'+i)).append(n).append("\"");
            if(value instanceof Number) sheet.append("><v>").append(value).append("</v></c>");
            else sheet.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(text(value))).append("</t></is></c>");
        }
        sheet.append("</row>");
    }
    private static byte[] xlsx(ReportService.Report r) {
        StringBuilder sheet=new StringBuilder("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        xlsxRow(sheet,labels(r),1);
        int n=2;
        for(List<?> row:r.rows()) xlsxRow(sheet,row,n++);
        sheet.append("</sheetData></worksheet>");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(bytes)) {
            zipText(zip,"[Content_Types].xml",CONTENT_TYPES);
            zipText(zip,"_rels/.rels",ROOT_RELS);
            zipText(zip,"xl/workbook.xml",WORKBOOK);
            zipText(zip,"xl/_rels/workbook.xml.rels",BOOK_RELS);
            zipText(zip,"xl/worksheets/report.xml",sheet.toString());
        } catch(IOException e){throw new UncheckedIOException(e);}
        return bytes.toByteArray();
    }
    private static void zipText(ZipOutputStream zip,String path,String xml)throws IOException{
        zip.putNextEntry(new ZipEntry(path));zip.write(xml.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }

    /** Renders a bounded list of plain text lines as a business-document PDF. */
    public static byte[] documentPdf(String title, String note, List<String> lines) {
        var document = new ReportService.Report(title, note, List.of(new ReportService.Column("Details", "text")),
                lines.stream().map(line -> List.<Object>of(line)).toList(), 0, lines.size(), false, null, null);
        return pdf(document, false);
    }

    // Plain, paginated PDF with fixed object references. Rich Unicode is preserved by XLSX/CSV.
    private static byte[] pdf(ReportService.Report r) {
        return pdf(r, true);
    }
    private static byte[] pdf(ReportService.Report r, boolean report) {
        final int perPage=40;
        int[] widths=report?pdfWidths(r):new int[]{138};
        int pageWidth=Math.max(842,(int)Math.ceil(48+5.4*(Arrays.stream(widths).sum()+widths.length)));
        int pages=Math.max(1,(r.rows().size()+perPage-1)/perPage);
        List<byte[]> objects=new ArrayList<>();
        objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
        StringBuilder kids=new StringBuilder();
        for(int i=0;i<pages;i++) kids.append(4+2*i).append(" 0 R ");
        objects.add(ascii("<< /Type /Pages /Kids ["+kids+"] /Count "+pages+" >>"));
        objects.add(ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>"));
        for(int i=0;i<pages;i++){
            objects.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+pageWidth+" 595] /Resources << /Font << /F1 3 0 R >> >> /Contents "+(5+2*i)+" 0 R >>"));
            StringBuilder lines=new StringBuilder("BT /F1 9 Tf 12 TL 24 563 Td\n");
            pdfLine(lines,"CRM-New  |  "+r.name()+"  |  Page "+(i+1)+" of "+pages);
            if (report) pdfLine(lines,r.from()==null?"Current view":r.from()+" to "+r.to()+" (IST)");
            pdfLine(lines,r.note());
            if (report) pdfLine(lines,"Long cells are shortened; use CSV or XLSX for complete text and Unicode.");
            pdfLine(lines,"");
            if (report) pdfLine(lines,pdfRow(labels(r),widths));
            int start=i*perPage,end=Math.min(r.rows().size(),start+perPage);
            for(int j=start;j<end;j++) pdfLine(lines,pdfRow(r.rows().get(j),widths));
            if(r.rows().isEmpty()) pdfLine(lines,"No records match the report.");
            lines.append("ET\n");
            byte[] stream=lines.toString().getBytes(WIN);
            ByteArrayOutputStream wrapped=new ByteArrayOutputStream();
            wrapped.writeBytes(ascii("<< /Length "+stream.length+" >>\nstream\n"));
            wrapped.writeBytes(stream);wrapped.writeBytes(ascii("endstream"));
            objects.add(wrapped.toByteArray());
        }
        ByteArrayOutputStream file=new ByteArrayOutputStream();
        file.writeBytes(ascii("%PDF-1.4\n"));
        List<Integer> offsets=new ArrayList<>();
        for(byte[] body:objects){
            offsets.add(file.size());file.writeBytes(ascii(offsets.size()+" 0 obj\n"));
            file.writeBytes(body);file.writeBytes(ascii("\nendobj\n"));
        }
        int xref=file.size();
        file.writeBytes(ascii("xref\n0 "+(1+objects.size())+"\n0000000000 65535 f \n"));
        for(int off:offsets) file.writeBytes(ascii(String.format(Locale.ROOT,"%010d 00000 n \n",off)));
        file.writeBytes(ascii("trailer\n<< /Size "+(objects.size()+1)+" /Root 1 0 R >>\nstartxref\n"+xref+"\n%%EOF\n"));
        return file.toByteArray();
    }
    private static int[] pdfWidths(ReportService.Report report) {
        int n=report.columns().size();
        int[] widths=new int[n];
        for(int i=0;i<n;i++){
            var column=report.columns().get(i);
            widths[i]=Math.max(8,column.label().length());
            int cap="text".equals(column.type())?(n>5?26:40):40;
            for(var row:report.rows()){
                String s=text(row.get(i));
                widths[i]=Math.max(widths[i],Math.min(cap,s.codePointCount(0,s.length())));
            }
        }
        return widths;
    }
    private static String pdfRow(List<?> row,int[] widths) {
        StringBuilder line=new StringBuilder();
        for(int i=0;i<row.size();i++){
            int width=widths[i];
            String s=text(row.get(i)).replaceAll("\\p{Cntrl}"," ");
            s=s.codePoints().limit(width+1L).collect(StringBuilder::new,StringBuilder::appendCodePoint,StringBuilder::append).toString();
            if(s.codePointCount(0,s.length())>width) s=s.substring(0,s.offsetByCodePoints(0,width-1))+"~";
            line.append(String.format(Locale.ROOT,"%-"+width+"s ",s));
        }
        return line.toString();
    }
    private static void pdfLine(StringBuilder out,String line){
        out.append("(").append(line.replace("\\","\\\\").replace("(","\\(").replace(")","\\)")).append(") Tj T*\n");
    }
    private static byte[] ascii(String text){return text.getBytes(StandardCharsets.US_ASCII);}
}
