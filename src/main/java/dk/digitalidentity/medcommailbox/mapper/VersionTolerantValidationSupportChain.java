package dk.digitalidentity.medcommailbox.mapper;

import ca.uhn.fhir.context.support.IValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.instance.model.api.IBaseResource;

import java.util.Objects;

/**
 * A {@link ValidationSupportChain} that retries a failed canonical URL lookup with the
 * {@code |version} suffix removed.
 * <p>
 * The MedCom implementation guides reference profiles by versioned canonical URL, for example
 * {@code http://hl7.org/fhir/StructureDefinition/Patient|4.0.1}. The stock chain looks those up
 * verbatim and finds nothing, because the loaded StructureDefinitions are indexed under their
 * unversioned URL. Every profile reference then fails to resolve — including the FHIR core
 * profiles — and the validator reports the resulting slicing and cardinality collapse as errors.
 * <p>
 * Measured on 2026-08-04: without this, validating our CareCommunication bundles produced 574
 * errors, of which 572 were this artefact. With it, 2 remain.
 */
public class VersionTolerantValidationSupportChain extends ValidationSupportChain {

	public VersionTolerantValidationSupportChain(IValidationSupport... validationSupportModules) {
		super(validationSupportModules);
	}

	@Override
	public IBaseResource fetchStructureDefinition(String url) {
		IBaseResource resource = super.fetchStructureDefinition(url);
		if (resource != null) {
			return resource;
		}
		String unversioned = stripVersion(url);
		return Objects.equals(unversioned, url) ? null : super.fetchStructureDefinition(unversioned);
	}

	@Override
	public <T extends IBaseResource> T fetchResource(Class<T> type, String uri) {
		T resource = super.fetchResource(type, uri);
		if (resource != null) {
			return resource;
		}
		String unversioned = stripVersion(uri);
		return Objects.equals(unversioned, uri) ? null : super.fetchResource(type, unversioned);
	}

	private static String stripVersion(String url) {
		int pipe = url == null ? -1 : url.indexOf('|');
		return pipe > 0 ? url.substring(0, pipe) : url;
	}

}
