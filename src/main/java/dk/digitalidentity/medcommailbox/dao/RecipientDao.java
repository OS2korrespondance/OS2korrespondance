package dk.digitalidentity.medcommailbox.dao;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import dk.digitalidentity.medcommailbox.model.entity.Recipient;

import java.util.Optional;

public interface RecipientDao extends JpaRepository<Recipient, Long>, JpaSpecificationExecutor<Recipient> {

	Optional<Recipient> findByEanIdentifier(String eanIdentifier);
}
