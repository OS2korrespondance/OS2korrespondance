package dk.digitalidentity.medcommailbox.controller.mvc;

import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import dk.digitalidentity.medcommailbox.security.RequireUserAccess;
import org.dom4j.DocumentHelper;
import org.dom4j.io.OutputFormat;
import org.dom4j.io.XMLWriter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.ReceivedReceipt;
import dk.digitalidentity.medcommailbox.model.entity.enums.ReceiptType;
import dk.digitalidentity.medcommailbox.service.MedcomLogService;
import lombok.Value;
import lombok.With;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Controller
@RequireUserAccess
public class MedcomLogController {
	
	@Autowired
	private MedcomLogService logService;
	
	@GetMapping("/logs")
	public String getLogs(Model model) {
		model.addAttribute("logsIncomming", logService.getByIncomming(true));
		Map<Long, List<ReceivedReceipt>> receipts = logService.getReceivedReceiptsByLogId();
		// Én række pr. modtaget kvittering, så en ny ikke skjuler den forrige (Acknowledgement Receive 3.4.2).
		model.addAttribute("rowsOutgoing", logService.getByIncomming(false).stream()
				.flatMap(log -> receipts.containsKey(log.getId())
						? receipts.get(log.getId()).stream().map(receipt -> ReceiptRow.of(log, receipt))
						: Stream.of(ReceiptRow.of(log)))
				.toList());
		return "medcom_logs";
	}

	@GetMapping("/logs/{id}")
	public String getLog(Model model, @PathVariable long id) {
		MedcomLog log = logService.getById(id);
		if (log == null) {
			return "redirect:/logs";
		}

		List<ReceiptRow> receipts = logService.getReceivedReceipts(log).stream()
				.map(receipt -> ReceiptRow.of(log, receipt))
				.map(row -> row.withReceiptXml(row.getReceiptXml() != null ? prettyPrintXml(row.getReceiptXml()) : null))
				.toList();
		model.addAttribute("receipts", receipts);

		if (log.getMailS3FileKey() != null) {
			log.setMailXml("Beskeden er for stor til at vises her. Den ligger i S3 som " + log.getMailS3FileKey() + ".");
		}
		else if (log.getMailXml() != null) {
			log.setMailXml(prettyPrintXml(log.getMailXml()));
		}

		if (receipts.isEmpty() && log.getReceiptXml() != null) {
			log.setReceiptXml(prettyPrintXml(log.getReceiptXml()));
		}

		model.addAttribute("log", log);
		return "view_log";		
	}
	
	@Value
	@With
	public static class ReceiptRow {
		MedcomLog log;
		LocalDateTime receiptTts;
		ReceiptType receiptType;
		String negativeReceiptReason;
		String receiptXml;

		static ReceiptRow of(MedcomLog log, ReceivedReceipt receipt) {
			return new ReceiptRow(log, receipt.getReceivedTts(), receipt.getReceiptType(), receipt.getNegativeReceiptReason(), receipt.getReceiptXml());
		}

		/** Modtagne beskeder og afsendte uden kvittering. */
		static ReceiptRow of(MedcomLog log) {
			return new ReceiptRow(log, log.getReceiptTts(), log.getReceiptType(), log.getNegativeReceiptReason(), log.getReceiptXml());
		}
	}

	private String prettyPrintXml(String xmlString) {
		if (xmlString.stripLeading().startsWith("{")) {
			return xmlString;
		}
	    try {
	        OutputFormat format = OutputFormat.createPrettyPrint();
	        format.setIndentSize(4);
	        format.setSuppressDeclaration(false);
	        format.setEncoding("UTF-8");

	        org.dom4j.Document document = DocumentHelper.parseText(xmlString);
	        StringWriter sw = new StringWriter();
	        XMLWriter writer = new XMLWriter(sw, format);
	        writer.write(document);
	        return sw.toString();
	    } catch (Exception e) {
	    	log.error("Failed to pretty print xml token: " + xmlString);
	        return xmlString;
	    }
	}
}
