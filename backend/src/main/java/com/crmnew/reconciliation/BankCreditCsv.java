package com.crmnew.reconciliation;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

final class BankCreditCsv {
    static final int MAX_BYTES = 256 * 1024;
    static final int MAX_ROWS = 1000;
    private static final Pattern REF = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_./:-]{0,99}");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern MONEY = Pattern.compile("[0-9]{1,17}(?:\\.[0-9]{1,2})?");
    private static final Set<String> TYPES = Set.of("text/csv", "application/csv", "application/vnd.ms-excel",
            "application/octet-stream", "text/plain");

    record Row(String reference, LocalDate date, BigDecimal amount) {}

    private BankCreditCsv() {}

    static List<Row> parse(MultipartFile file, LocalDate today) {
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".csv"))
            throw problem("Choose a .csv file");
        String type = file.getContentType();
        if (type != null && !TYPES.contains(type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT)))
            throw problem("Unsupported content type for CSV");
        if (file.isEmpty()) throw problem("The CSV is empty");
        if (file.getSize() > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "CSV limit is 256 KiB");
        final String content;
        try (var stream = file.getInputStream()) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES)
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "CSV limit is 256 KiB");
            content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ex) {
            throw problem("The CSV must use UTF-8");
        } catch (IOException ex) {
            throw problem("Could not read the CSV");
        }
        String csv = content.startsWith("\ufeff") ? content.substring(1) : content;
        String[] lines = csv.split("\\r?\\n", -1);
        if (!"reference,credit_date,amount".equals(lines[0]))
            throw problem("Expected CSV header: reference,credit_date,amount");
        var rows = new ArrayList<Row>();
        var refs = new HashSet<String>();
        for (int i = 1; i < lines.length; i++) {
            if (i == lines.length - 1 && lines[i].isEmpty()) break;
            if (rows.size() == MAX_ROWS) throw problem("At most 1,000 credits per file are allowed");
            String[] parts = lines[i].split(",", -1);
            if (parts.length != 3 || !REF.matcher(parts[0]).matches() || !DATE.matcher(parts[1]).matches()
                    || !MONEY.matcher(parts[2]).matches()) throw problem("Invalid unquoted CSV fields on row " + (i + 1));
            final LocalDate date;
            try { date = LocalDate.parse(parts[1]); }
            catch (DateTimeParseException ex) { throw problem("Invalid date on row " + (i + 1)); }
            if (date.getYear() < 1900 || date.isAfter(today))
                throw problem("Credit date must be historical or today on row " + (i + 1));
            BigDecimal amount = new BigDecimal(parts[2]).setScale(2);
            if (amount.signum() <= 0) throw problem("Credit amount must be positive on row " + (i + 1));
            if (!refs.add(parts[0])) throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Duplicate reference on row " + (i + 1));
            rows.add(new Row(parts[0], date, amount));
        }
        if (rows.isEmpty()) throw problem("No bank credits in the CSV");
        return List.copyOf(rows);
    }

    private static ResponseStatusException problem(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}
