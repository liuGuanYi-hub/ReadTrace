package com.readtrace.server.sync;

import com.readtrace.server.auth.AuthContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/sync/covers")
public class BookCoverController {

    private final BookCoverService bookCoverService;

    public BookCoverController(BookCoverService bookCoverService) {
        this.bookCoverService = bookCoverService;
    }

    @PutMapping("/{coverId}")
    public BookCoverService.CoverMeta upload(
            HttpServletRequest httpRequest,
            @PathVariable("coverId") String coverId
    ) throws IOException {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        byte[] bytes = bookCoverService.readBounded(httpRequest.getInputStream());
        return bookCoverService.saveCover(ctx, coverId, bytes);
    }

    @GetMapping("/{coverId}")
    public ResponseEntity<byte[]> get(
            HttpServletRequest httpRequest,
            @PathVariable("coverId") String coverId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        Optional<BookCoverService.CoverData> dataOpt = bookCoverService.getCover(ctx, coverId);
        if (dataOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        BookCoverService.CoverData data = dataOpt.get();
        String etag = "\"" + data.sha256() + "\"";
        String ifNoneMatch = httpRequest.getHeader(HttpHeaders.IF_NONE_MATCH);
        CacheControl cc = CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate();
        if (ifNoneMatch != null && (ifNoneMatch.equals(etag) || ifNoneMatch.equals(data.sha256()))) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .cacheControl(cc)
                    .eTag(etag)
                    .header("X-Content-Type-Options", "nosniff")
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(data.contentType()))
                .contentLength(data.bytes().length)
                .cacheControl(cc)
                .eTag(etag)
                .header("X-Content-Type-Options", "nosniff")
                .body(data.bytes());
    }

    @DeleteMapping("/{coverId}")
    public Map<String, Boolean> delete(
            HttpServletRequest httpRequest,
            @PathVariable("coverId") String coverId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return Map.of("deleted", bookCoverService.deleteCover(ctx, coverId));
    }
}
