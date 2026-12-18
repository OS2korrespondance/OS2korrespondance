package dk.digitalidentity.medcommailbox.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import dk.digitalidentity.medcommailbox.model.entity.MedcomLog;
import dk.digitalidentity.medcommailbox.model.entity.ReceivedReceipt;

public interface ReceivedReceiptDao extends JpaRepository<ReceivedReceipt, Long> {
	List<ReceivedReceipt> findByLogOrderByReceivedTtsAscIdAsc(MedcomLog log);
	List<ReceivedReceipt> findByLogIncommingFalse();
}
