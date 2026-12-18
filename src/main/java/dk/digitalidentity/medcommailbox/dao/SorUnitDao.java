package dk.digitalidentity.medcommailbox.dao;

import dk.digitalidentity.medcommailbox.model.entity.SorUnit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SorUnitDao extends JpaRepository<SorUnit, String> {

	List<SorUnit> findByYdernummer(String ydernummer);
}
