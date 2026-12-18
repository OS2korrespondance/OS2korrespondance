package dk.digitalidentity.medcommailbox.service;

import dk.digitalidentity.medcommailbox.config.MedcomMailboxConfiguration;
import dk.digitalidentity.medcommailbox.service.receivers.MedcomReceiver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MedcomReceiveServiceTest {

	private static final String KEY = "in/kvittering.xml";

	@Spy
	private MedcomMailboxConfiguration configuration = new MedcomMailboxConfiguration();
	@Spy
	private List<MedcomReceiver> receivers = new ArrayList<>();
	@Mock
	private S3Service s3Service;
	@Mock
	private FailedS3KeyService failedS3KeyService;
	@InjectMocks
	private MedcomReceiveService service;

	@Test
	void positiveVansReceiptIsDeletedWithoutAlarm() throws Exception {
		receive(envelope("<PositiveMessage><OriginalEnvelopeIdentifier>1b4e28ba-2fa1-11d2-883f-0016d3cca427</OriginalEnvelopeIdentifier></PositiveMessage>"));

		verify(s3Service).delete(KEY);
		verify(failedS3KeyService, never()).save(any());
	}

	@Test
	void negativeVansReceiptIsKeptAsFailed() throws Exception {
		receive(envelope("<NegativeMessage><Error><Description>Modtager ukendt</Description></Error></NegativeMessage>"));

		verify(failedS3KeyService).save(any());
		verify(s3Service, never()).delete(KEY);
	}

	private void receive(String xml) throws Exception {
		when(s3Service.getFileKeysFromFolder(any())).thenReturn(List.of(KEY));
		when(s3Service.downloadBytes(KEY)).thenReturn(xml.getBytes(StandardCharsets.UTF_8));
		service.receive();
	}

	private static String envelope(String receipt) {
		return """
				<?xml version="1.0" encoding="UTF-8"?>
				<VANSEnvelope xmlns="urn:oio:medcom:vans-envelope:1.0.4">
				    <SenderID EndPointType="EAN">5790000000001</SenderID>
				    <Receipt>%s</Receipt>
				</VANSEnvelope>
				""".formatted(receipt);
	}
}
