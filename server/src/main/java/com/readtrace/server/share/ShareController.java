package com.readtrace.server.share;

import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.share.ShareDtos.CreateShareLinkRequest;
import com.readtrace.server.share.ShareDtos.CreateShareLinkResponse;
import com.readtrace.server.share.ShareDtos.RevokeShareResponse;
import com.readtrace.server.share.ShareDtos.ShareLinkListResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ShareController {

    private final ShareService shareService;

    public ShareController(ShareService shareService) {
        this.shareService = shareService;
    }

    @PostMapping("/share/links")
    public CreateShareLinkResponse create(
            HttpServletRequest httpRequest,
            @Valid @RequestBody CreateShareLinkRequest request
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return shareService.createShareLink(ctx.userId(), request);
    }

    @GetMapping("/share/links")
    public ShareLinkListResponse list(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return shareService.listShareLinks(ctx.userId());
    }

    @DeleteMapping("/share/links/{id}")
    public RevokeShareResponse revoke(
            HttpServletRequest httpRequest,
            @PathVariable("id") long linkId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        shareService.revokeShareLink(ctx.userId(), linkId);
        return new RevokeShareResponse(true);
    }

    /** 免登录公开只读分享页：严格 CSP 与 HTML 转义，不含任何账号隐私 */
    @GetMapping(path = "/s/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> publicView(@PathVariable("token") String token) {
        ShareService.RenderedShareResult rendered = shareService.renderPublicShare(token);
        return ResponseEntity.status(rendered.statusCode())
                .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src https: data:;")
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .body(rendered.html());
    }

    /** 年度回顾内嵌的精选作品详情页：随父分享链接一并撤销/过期 */
    @GetMapping(path = "/s/{token}/work/{index}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> publicWorkView(
            @PathVariable("token") String token,
            @PathVariable("index") int index
    ) {
        ShareService.RenderedShareResult rendered = shareService.renderPublicShareWork(token, index);
        return ResponseEntity.status(rendered.statusCode())
                .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src https: data:;")
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .body(rendered.html());
    }
}
