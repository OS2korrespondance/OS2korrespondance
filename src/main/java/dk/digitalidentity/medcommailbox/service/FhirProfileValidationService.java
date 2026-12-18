package dk.digitalidentity.medcommailbox.service;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.context.support.IValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import ca.uhn.fhir.validation.SingleValidationMessage;
import ca.uhn.fhir.validation.ValidationResult;
import dk.digitalidentity.medcommailbox.mapper.FhirAcknowledgementMapper;
import dk.digitalidentity.medcommailbox.mapper.VersionTolerantValidationSupportChain;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.NpmPackageValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.SnapshotGeneratingValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.CodeSystem;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Validates FHIR resources against the MedCom implementation guides.
 * <p>
 * The guides ship with the application as npm packages under {@code /fhir-packages/}, and are
 * needed at runtime because the receive flow has to tell a conforming message from a broken one
 * to decide between a positive and a negative acknowledgement.
 * <p>
 * CareCommunication and Acknowledgement depend on different versions of the same packages, so each
 * gets its own chain with exactly the versions its package.json names. A chain is built on first
 * use, which takes a few seconds, and then kept.
 */
@Slf4j
@Service
public class FhirProfileValidationService {

	private static final List<String> CARE_COMMUNICATION_PACKAGES = List.of(
			"medcom.fhir.dk.carecommunication-5.0.4.tgz",
			"medcom.fhir.dk.messagedefinitions-1.0.0.tgz",
			"medcom.fhir.dk.messaging-4.0.2.tgz",
			"medcom.fhir.dk.core-3.0.1.tgz",
			"medcom.fhir.dk.terminology-2.0.1.tgz",
			"hl7.fhir.dk.core-3.4.0.tgz");

	private static final List<String> ACKNOWLEDGEMENT_PACKAGES = List.of(
			"medcom.fhir.dk.acknowledgement-2.0.3.tgz",
			"medcom.fhir.dk.messaging-2.1.0.tgz",
			"medcom.fhir.dk.core-2.0.1.tgz",
			"medcom.fhir.dk.terminology-1.4.0.tgz",
			"hl7.fhir.dk.core-2.0.0.tgz");

	private final FhirContext fhirContext;
	private final LazyChain careCommunication = new LazyChain(CARE_COMMUNICATION_PACKAGES);
	private final LazyChain acknowledgement = new LazyChain(ACKNOWLEDGEMENT_PACKAGES);

	public FhirProfileValidationService(FhirContext fhirContext) {
		this.fhirContext = fhirContext;
	}

	/**
	 * The display name a CodeSystem gives a code, in the terminology version the message is
	 * validated against, or empty if the code is unknown.
	 * <p>
	 * {@code Coding.display} is optional but validated against the CodeSystem, so an invented one is
	 * an error — and one the profile validation above does <em>not</em> report. Two wrong displays
	 * shipped past every test we had and were caught only by MedCom's test bed.
	 */
	public Optional<String> lookupDisplay(IBaseResource message, String system, String code) {
		IBaseResource fetched = validationSupportFor(message).fetchCodeSystem(system);
		if (!(fetched instanceof CodeSystem codeSystem)) {
			return Optional.empty();
		}
		return findConcept(codeSystem.getConcept(), code);
	}

	private static Optional<String> findConcept(List<CodeSystem.ConceptDefinitionComponent> concepts, String code) {
		for (CodeSystem.ConceptDefinitionComponent concept : concepts) {
			if (code.equals(concept.getCode())) {
				return Optional.ofNullable(concept.getDisplay());
			}
			Optional<String> nested = findConcept(concept.getConcept(), code);
			if (nested.isPresent()) {
				return nested;
			}
		}
		return Optional.empty();
	}

	/**
	 * Every error and fatal the resource produces, formatted as {@code location: message}.
	 * An empty list means the resource conforms to the profiles it declares.
	 * <p>
	 * Warnings and information are dropped. MedCom's own guides emit plenty of both, and a
	 * conformant message is allowed to produce them.
	 */
	public List<String> findErrors(IBaseResource resource) {
		ValidationResult result = chainFor(resource).get().validator().validateWithResult(resource);
		return result.getMessages().stream()
				.filter(message -> message.getSeverity() == ResultSeverityEnum.ERROR
						|| message.getSeverity() == ResultSeverityEnum.FATAL)
				.map(FhirProfileValidationService::format)
				.toList();
	}

	public boolean isValid(IBaseResource resource) {
		return findErrors(resource).isEmpty();
	}

	private static String format(SingleValidationMessage message) {
		return message.getLocationString() + ": " + message.getMessage();
	}

	/** Profiles and terminology in exactly the versions the message's own IG builds on. */
	public IValidationSupport validationSupportFor(IBaseResource message) {
		return chainFor(message).get().support();
	}

	private LazyChain chainFor(IBaseResource resource) {
		return resource instanceof Bundle bundle && FhirAcknowledgementMapper.isAcknowledgement(bundle)
				? acknowledgement
				: careCommunication;
	}

	// ── Lazy chains ─────────────────────────────────────────────────────────

	private record Chain(ValidationSupportChain support, FhirValidator validator) {
	}

	private final class LazyChain {

		private final List<String> packages;
		private volatile Chain chain;

		LazyChain(List<String> packages) {
			this.packages = packages;
		}

		Chain get() {
			Chain existing = chain;
			if (existing != null) {
				return existing;
			}
			synchronized (this) {
				if (chain == null) {
					chain = build(packages);
				}
				return chain;
			}
		}
	}

	private Chain build(List<String> packages) {
		long start = System.currentTimeMillis();
		NpmPackageValidationSupport npmSupport = new NpmPackageValidationSupport(fhirContext);
		for (String fileName : packages) {
			String packagePath = "/fhir-packages/" + fileName;
			if (FhirProfileValidationService.class.getResource(packagePath) == null) {
				throw new IllegalStateException("Missing FHIR npm package on the classpath: " + packagePath);
			}
			try {
				npmSupport.loadPackageFromClasspath(packagePath);
			}
			catch (IOException e) {
				throw new IllegalStateException("Cannot load FHIR npm package " + packagePath, e);
			}
		}

		ValidationSupportChain support = new VersionTolerantValidationSupportChain(
				npmSupport,
				new DefaultProfileValidationSupport(fhirContext),
				new CommonCodeSystemsTerminologyService(fhirContext),
				new InMemoryTerminologyServerValidationSupport(fhirContext),
				new SnapshotGeneratingValidationSupport(fhirContext)
		);

		FhirValidator validator = fhirContext.newValidator();
		validator.registerValidatorModule(new FhirInstanceValidator(support));
		log.info("FHIR profile validation chain for {} built in {} ms",
				packages.getFirst(), System.currentTimeMillis() - start);
		return new Chain(support, validator);
	}

}
