package dk.digitalidentity.medcommailbox.controller.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.MockedStatic;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.Sender;
import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.Patient;
import dk.digitalidentity.medcommailbox.model.entity.Recipient;
import dk.digitalidentity.medcommailbox.model.entity.Reference;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReferenceType;
import dk.digitalidentity.medcommailbox.security.SecurityUtil;
import dk.digitalidentity.medcommailbox.service.AuditLogService;
import dk.digitalidentity.medcommailbox.service.MailService;
import dk.digitalidentity.medcommailbox.service.MedcomSenderService;
import dk.digitalidentity.medcommailbox.service.RecipientService;
import dk.digitalidentity.medcommailbox.session.UserSession;

@ExtendWith(MockitoExtension.class)
class MailRestControllerTest {

	@Mock
	private MailService mailService;
	@Mock
	private RecipientService recipientService;
	@Mock
	private MedcomMailboxConfiguration configuration;
	@Mock
	private MedcomSenderService senderService;
	@Mock
	private AuditLogService auditLogService;
	@Mock
	private UserSession userSession;

	@InjectMocks
	private MailRestController controller;

	@Test
	void fhirForwardKeepsThePatientOfTheDraft() {
		Patient original = new Patient();
		original.setName("Oprindelig Patient");
		original.setCpr("2509479989");
		Mail draft = new Mail();
		draft.setForwardedFrom(new Mail());
		draft.setPatient(original);

		Sender sender = new Sender();
		sender.setIdentifier("afsender");
		sender.setEanIdentifier("5790000000001");
		when(mailService.getById(1L)).thenReturn(draft);
		when(userSession.ownsDraft(1L)).thenReturn(true);
		when(mailService.save(any())).thenAnswer(call -> call.getArgument(0));
		when(recipientService.findByEanIdentifier("5790000000002")).thenReturn(Optional.of(recipient(true, true)));
		when(configuration.isFhirEnabled()).thenReturn(true);
		when(configuration.getSenders()).thenReturn(List.of(sender));

		// Formularen har ingen patientfelter ved FHIR-videresendelse.
		try (MockedStatic<SecurityUtil> security = mockStatic(SecurityUtil.class)) {
			security.when(() -> SecurityUtil.getLocationNumberConstraint(any(), any())).thenReturn(Set.of("5790000000001"));
			controller.sendMail(new MailRestController.MailDTO("Emne", "Tekst", "5790000000002", false, "inaktiv",
					null, "", false, "afsender", null,
					"other", "Forfatter", "SYGEPLEJERSKE", null, "12345678"), 1L);
		}

		assertThat(draft.getPatient()).isSameAs(original);
		assertThat(original.getName()).isEqualTo("Oprindelig Patient");
		assertThat(original.getCpr()).isEqualTo("2509479989");
	}

	@Test
	void rejectsFilesToARecipientThatCannotReceiveThem() {
		Mail draft = new Mail();
		Reference file = new Reference();
		file.setReferenceType(ReferenceType.BIN);
		draft.getReferences().add(file);
		when(mailService.getById(1L)).thenReturn(draft);
		when(userSession.ownsDraft(1L)).thenReturn(true);
		when(recipientService.findByEanIdentifier("5790000000002")).thenReturn(Optional.of(recipient(true, false)));

		assertThatThrownBy(() -> controller.sendMail(dto(false, "5790000000002"), 1L))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("kan ikke modtage bilag");
	}

	@Test
	void rejectsANewMessageToARecipientNoLongerInSor() {
		when(mailService.getById(1L)).thenReturn(new Mail());
		when(userSession.ownsDraft(1L)).thenReturn(true);
		when(recipientService.findByEanIdentifier("5790000000002")).thenReturn(Optional.of(recipient(false, true)));

		assertThatThrownBy(() -> controller.sendMail(dto(false, "5790000000002"), 1L))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("kan ikke længere modtage");
	}

	@Test
	void answersASenderThatIsNotInSor() {
		Mail draft = new Mail();
		draft.setAnswerTo(new Mail());
		draft.setRecipient(recipient(false, true));
		draft.setAssociatedIdentifier("5790000000001");
		Sender sender = new Sender();
		sender.setIdentifier("afsender");
		sender.setEanIdentifier("5790000000001");
		when(mailService.getById(1L)).thenReturn(draft);
		when(userSession.ownsDraft(1L)).thenReturn(true);
		when(mailService.save(any())).thenAnswer(call -> call.getArgument(0));
		when(configuration.isFhirEnabled()).thenReturn(true);
		when(configuration.getSenders()).thenReturn(List.of(sender));

		try (MockedStatic<SecurityUtil> security = mockStatic(SecurityUtil.class)) {
			security.when(() -> SecurityUtil.getLocationNumberConstraint(any(), any())).thenReturn(Set.of("5790000000001"));
			controller.sendMail(dto(true, ""), 1L);
		}

		verify(senderService).sendMessage(draft, sender);
	}

	private static Recipient recipient(boolean active, boolean canReceiveAttachments) {
		Recipient recipient = new Recipient();
		recipient.setActive(active);
		recipient.setCanReceiveAttachments(canReceiveAttachments);
		return recipient;
	}

	private static MailRestController.MailDTO dto(boolean answer, String recipientEan) {
		return new MailRestController.MailDTO("Emne", "Tekst", recipientEan, answer, "inaktiv",
				null, "", false, "afsender", null,
				"other", "Forfatter", "SYGEPLEJERSKE", null, "12345678");
	}
}
