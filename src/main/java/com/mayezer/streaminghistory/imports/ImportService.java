package com.mayezer.streaminghistory.imports;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.multipart.MultipartFile;

import com.mayezer.streaminghistory.history.HistoryData.Page;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;

@Service
public class ImportService {
    private final NetflixCsvParser parser;
    private final ImportRepository repository;
    public ImportService(NetflixCsvParser parser, ImportRepository repository) {
        this.parser = parser; this.repository = repository;
    }

    public UUID upload(String source, String format, String scope, boolean confirmNewScope, MultipartFile file) {
        if (!"NETFLIX".equals(source) || !NetflixCsvParser.FORMAT.equals(format))
            throw new HistoryProblem(415, "Fonte ou versão de formato não suportada. Selecione Netflix CSV.");
        if (scope == null || !scope.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,99}"))
            throw new HistoryProblem(422, "Perfil: use um código de 1–100 letras sem acentos, números, hífen ou sublinhado; não use e-mail.");
        byte[] bytes;
        try (var input = file.getInputStream()) { bytes = input.readNBytes(NetflixCsvParser.MAX_BYTES + 1); }
        catch (IOException ex) { throw new HistoryProblem(422, "Não foi possível ler o arquivo. Envie-o novamente."); }
        var items = parser.parse(bytes);
        String hash;
        try { hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
        return repository.save(scope, confirmNewScope, hash, items);
    }

    public List<String> scopes() { return repository.scopes(); }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Batch> batches(int page) { validatePage(page); return repository.batches(page); }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(UUID id, int page) { validatePage(page); return repository.report(id, page); }
    private static void validatePage(int page) {
        if (page < 0) throw new HistoryProblem(400, "Página inválida.");
    }
}
