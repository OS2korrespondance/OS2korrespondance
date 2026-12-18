package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.controller.rest.dto.AutoReplyForm;
import dk.digitalidentity.medcommailbox.model.entity.Inbox;
import dk.digitalidentity.medcommailbox.security.RequireAdminAccess;
import dk.digitalidentity.medcommailbox.service.AuditLogService;
import dk.digitalidentity.medcommailbox.service.InboxSubscriberService;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;


@SuppressWarnings("ClassEscapesDefinedScope")
@RequireAdminAccess
@RestController
public class AdminRestController {

	@Autowired
	private AuditLogService auditLogService;
	@Autowired
	private InboxSubscriberService subscriberService;

	record SubscriberForm(@NotNull String inboxEan, @NotEmpty String email) {}
	@ResponseBody
	@PostMapping("/rest/admin/settings/addSubscriber")
	public ResponseEntity<?> addSubscriber(@Valid @RequestBody SubscriberForm form) {
		subscriberService.addSubscriber(form.inboxEan, form.email);
		return new ResponseEntity<>(HttpStatus.CREATED);
	}

	@ResponseBody
	@PostMapping("/rest/admin/settings/removeSubscriber")
	public ResponseEntity<?> removeSubscriber(@Valid @RequestBody SubscriberForm form) {
		subscriberService.removeSubscriber(form.inboxEan, form.email);
		return new ResponseEntity<>(HttpStatus.OK);
	}

	record SubscriberNotifyForm(@NotNull String inboxEan, @NotEmpty String email, boolean value) {}

	@Transactional
	@ResponseBody
	@PostMapping("/rest/admin/settings/setSubscriberNotifyNewMessage")
	public ResponseEntity<?> setSubscriberNotifyNewMessage(@Valid @RequestBody SubscriberNotifyForm form) {
		subscriberService.setSubscriberNotifyNewMessage(form.inboxEan(), form.email(), form.value());
		return new ResponseEntity<>(HttpStatus.OK);
	}

	@Transactional
	@ResponseBody
	@PostMapping("/rest/admin/settings/setSubscriberNotifyNegativeReceipt")
	public ResponseEntity<?> setSubscriberNotifyNegativeReceipt(@Valid @RequestBody SubscriberNotifyForm form) {
		subscriberService.setSubscriberNotifyNegativeReceipt(form.inboxEan(), form.email(), form.value());
		return new ResponseEntity<>(HttpStatus.OK);
	}

	record NegativeReceiptNotifyForm(@NotNull String inboxEan, boolean value) {}

    @Transactional
	@ResponseBody
	@PostMapping("/rest/admin/settings/setNegativeReceiptNotification")
	public ResponseEntity<?> setNegativeReceiptNotification(@Valid @RequestBody NegativeReceiptNotifyForm form) {
        Inbox inbox = subscriberService.getOrCreateInbox(form.inboxEan);
        inbox.setNegativeReceiptNotification(form.value);
		return new ResponseEntity<>(HttpStatus.OK);
	}

	@Transactional
	@ResponseBody
	@PostMapping("/rest/admin/settings/setAutoReply")
	public ResponseEntity<?> setAutoReply(@Valid @RequestBody AutoReplyForm form) {
		if (form.startDate() != null && form.endDate() != null && form.endDate().isBefore(form.startDate())) {
			return new ResponseEntity<>("Slutdato må ikke være før startdato", HttpStatus.BAD_REQUEST);
		}
		Inbox inbox = subscriberService.getOrCreateInbox(form.inboxEan());
		inbox.setAutoReplyEnabled(form.enabled());
		inbox.setAutoReplySubject(form.subject());
		inbox.setAutoReplyMessage(form.message());
		inbox.setAutoReplyStartDate(form.startDate());
		inbox.setAutoReplyEndDate(form.endDate());
		return new ResponseEntity<>(HttpStatus.OK);
	}

	public record AutoDeleteForm(@NotNull String inboxEan, boolean enabled, int autoDeleteDays) {}
	@Transactional
	@PostMapping("/rest/admin/settings/setAutoDelete")
	public ResponseEntity<?> setAutoReply(@Valid @RequestBody AutoDeleteForm form) {
		if (form.enabled() && form.autoDeleteDays() < 1) {
			return new ResponseEntity<>("Antal dage skal være mindst 1", HttpStatus.BAD_REQUEST);
		}
		Inbox inbox = subscriberService.getOrCreateInbox(form.inboxEan());
		inbox.setAutoDeleteEnabled(form.enabled());
		inbox.setAutoDeleteDays(form.autoDeleteDays);
		return new ResponseEntity<>(HttpStatus.OK);
	}

}
