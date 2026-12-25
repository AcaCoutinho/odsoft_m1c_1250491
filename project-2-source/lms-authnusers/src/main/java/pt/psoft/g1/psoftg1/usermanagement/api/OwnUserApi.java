package pt.psoft.g1.psoftg1.usermanagement.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.psoft.g1.psoftg1.usermanagement.services.UpdateOwnUserRequest;
import pt.psoft.g1.psoftg1.usermanagement.services.UserService;

/**
 * The account of the token's owner. The library service calls it with the token it received from the client.
 */
@Tag(name = "OwnUser")
@RestController
@RequestMapping(path = "api/users/me")
@RequiredArgsConstructor
public class OwnUserApi {

    private final UserService userService;
    private final UserViewMapper userViewMapper;

    @GetMapping
    public UserView get(@AuthenticationPrincipal final Jwt jwt) {
        return userViewMapper.toUserView(userService.getUser(userId(jwt)));
    }

    @PatchMapping
    public UserView update(@AuthenticationPrincipal final Jwt jwt,
            @RequestBody @Valid final UpdateOwnUserRequest request) {
        return userViewMapper.toUserView(userService.updateOwnAccount(userId(jwt), request));
    }

    // The subject is "id,username". The id is used because the username may have changed since the login.
    private static Long userId(final Jwt jwt) {
        return Long.valueOf(jwt.getSubject().split(",")[0]);
    }
}
