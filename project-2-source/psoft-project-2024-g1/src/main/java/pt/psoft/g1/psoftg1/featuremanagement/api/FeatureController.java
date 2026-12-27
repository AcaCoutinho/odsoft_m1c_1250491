package pt.psoft.g1.psoftg1.featuremanagement.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.psoft.g1.psoftg1.featuremanagement.services.ChangeFeatureRequest;
import pt.psoft.g1.psoftg1.featuremanagement.services.FeatureService;

@Tag(name = "Features", description = "Who sees the features that are already deployed")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/features")
public class FeatureController {
	private final FeatureService featureService;

	@Operation(summary = "Gets the state of a feature")
	@GetMapping("/{name}")
	public FeatureView find(@PathVariable("name") final String name) {
		return FeatureView.of(featureService.find(name));
	}

	@Operation(summary = "Changes who sees a feature, at once and without a deploy (OFF is the kill switch)")
	@PutMapping("/{name}")
	public FeatureView change(@PathVariable("name") final String name,
			@RequestBody @Valid final ChangeFeatureRequest request, final Authentication authentication) {
		return FeatureView.of(featureService.change(name, request, authentication.getName()));
	}
}
