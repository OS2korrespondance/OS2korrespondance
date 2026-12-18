package dk.digitalidentity.medcommailbox.datatables;

import dk.digitalidentity.medcommailbox.datatables.model.RecipientDatatable;
import org.springframework.data.jpa.datatables.repository.DataTablesRepository;

public interface RecipientDatatableDao extends DataTablesRepository<RecipientDatatable, Long> {
}
