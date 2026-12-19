package com.mayezer.streaminghistory.imports;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;

@Component
public class NetflixCsvParser {
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final int MAX_RECORDS = 50_000;
    public static final String FORMAT = "netflix-viewing-history/v1";
    public static final String VERSION = "netflix-csv/1";

    public List<Item> parse(byte[] bytes) {
        if (bytes.length > MAX_BYTES) throw new HistoryProblem(413, "O arquivo excede 10 MiB.");
        String text;
        try { text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException ex) { throw invalid("O arquivo deve usar UTF-8 válido."); }
        if (text.indexOf('\0') >= 0) throw invalid("O arquivo contém caractere nulo não permitido.");
        var items = new ArrayList<Item>();
        var fields = new ArrayList<String>();
        var field = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        int record = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else { quoted = false; closed = true; }
                } else field.append(c);
            } else if (c == ',') {
                fields.add(field.toString()); field.setLength(0); closed = false;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r') {
                    if (i + 1 >= text.length() || text.charAt(i + 1) != '\n') throw malformed(record);
                    i++;
                }
                fields.add(field.toString());
                accept(fields, record++, items);
                fields.clear(); field.setLength(0); closed = false;
            } else if (c == '"' && field.isEmpty() && !closed) {
                quoted = true;
            } else {
                if (closed || c == '"') throw malformed(record);
                field.append(c);
            }
        }
        if (quoted) throw malformed(record);
        if (!fields.isEmpty() || !field.isEmpty() || closed) {
            fields.add(field.toString());
            accept(fields, record, items);
        }
        if (items.isEmpty()) throw invalid("O arquivo deve conter o cabeçalho Title,Date e ao menos um registro.");
        return List.copyOf(items);
    }

    private static void accept(List<String> fields, int record, List<Item> items) {
        if (fields.size() != 2) throw invalid("Registro CSV " + record + ": esperadas exatamente duas colunas.");
        if (record == 1) {
            if (!fields.equals(List.of("Title", "Date"))) throw invalid("Cabeçalho inválido. Use Title,Date, nessa ordem, sem BOM.");
            return;
        }
        if (items.size() == MAX_RECORDS) throw invalid("O arquivo excede 50.000 registros de dados.");
        String original = fields.get(0);
        String title = original.strip();
        String dateText = fields.get(1);
        var errors = new ArrayList<String>();
        if (title.isBlank()) errors.add("Título vazio.");
        if (original.codePointCount(0, original.length()) > 500) errors.add("Título excede 500 caracteres.");
        LocalDate date = null;
        if (dateText.matches("[0-9]{1,2}/[0-9]{1,2}/[0-9]{2}")) {
            String[] parts = dateText.split("/");
            try { date = LocalDate.of(2000 + Integer.parseInt(parts[2]), Integer.parseInt(parts[0]), Integer.parseInt(parts[1])); }
            catch (DateTimeException ex) { /* A data inválida permanece como item rejeitado. */ }
        }
        if (date == null) errors.add("Data inválida: use mês/dia/ano com dois dígitos (2000–2099).");
        items.add(new Item(record, original, title, dateText, date,
                errors.isEmpty() ? State.WAITING : State.REJECTED, errors.isEmpty() ? null : String.join(" ", errors)));
    }

    private static HistoryProblem malformed(int record) { return invalid("CSV malformado no registro " + record + ". Nenhum lote foi salvo."); }
    private static HistoryProblem invalid(String message) { return new HistoryProblem(422, message); }
}
