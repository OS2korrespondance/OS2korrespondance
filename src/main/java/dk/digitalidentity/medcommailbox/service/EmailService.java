package dk.digitalidentity.medcommailbox.service;

import java.util.Properties;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.config.properties.Email;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {
	private final MedcomMailboxConfiguration configuration;

	public boolean sendMessage(String recipients, String subject, String message) {
		Email emailConfig = configuration.getEmail();

		if (!emailConfig.isEnabled()) {
			log.warn("Email is disabled - not sending email to '{}' with subject '{}'", recipients, subject);
			return false;
		}

		if (!StringUtils.hasText(recipients)) {
			log.warn("No recipient given for email with subject '{}'", subject);
			return false;
		}

		log.info("Sending email '{}' to '{}'", subject, recipients);

		Transport transport = null;
		try {
			Session session = Session.getInstance(buildProperties(emailConfig));

			MimeMessage msg = new MimeMessage(session);
			msg.setFrom(new InternetAddress(emailConfig.getFrom(), resolveFromName(emailConfig)));
			msg.setRecipients(Message.RecipientType.TO, parseAddresses(recipients));
			msg.setSubject(subject, "UTF-8");
			msg.setContent(message, "text/html; charset=UTF-8");
			// Keeps very long lines (e.g. pasted base64 images) within the 998 character SMTP limit
			msg.setHeader("Content-Transfer-Encoding", "quoted-printable");

			transport = session.getTransport();
			transport.connect(emailConfig.getHost(), emailConfig.getUsername(), emailConfig.getPassword());
			transport.addTransportListener(new TransportErrorHandler());
			transport.sendMessage(msg, msg.getAllRecipients());

			return true;
		}
		catch (Exception ex) {
			log.error("Failed to send email '{}' to '{}'", subject, recipients, ex);
			return false;
		}
		finally {
			try {
				if (transport != null) {
					transport.close();
				}
			}
			catch (Exception ex) {
				log.warn("Error occurred while trying to terminate connection", ex);
			}
		}
	}

	private Properties buildProperties(Email emailConfig) {
		String protocol = emailConfig.getProtocol();
		String prefix = "mail." + protocol + ".";

		Properties props = new Properties();
		props.setProperty("mail.transport.protocol", protocol);
		props.setProperty(prefix + "port", emailConfig.getPort());
		props.setProperty(prefix + "auth", String.valueOf(emailConfig.isAuth()));
		props.setProperty(prefix + "starttls.enable", String.valueOf(emailConfig.isStartTlsEnabled()));
		props.setProperty(prefix + "starttls.required", String.valueOf(emailConfig.isStartTlsRequired()));

		return props;
	}

	private String resolveFromName(Email emailConfig) {
		return StringUtils.hasText(emailConfig.getFromName()) ? emailConfig.getFromName() : emailConfig.getFrom();
	}

	private InternetAddress[] parseAddresses(String addresses) throws Exception {
		// InternetAddress.parse understands commas, so normalize semicolons first
		return InternetAddress.parse(addresses.replaceAll("\\s*;\\s*", ","));
	}
}
