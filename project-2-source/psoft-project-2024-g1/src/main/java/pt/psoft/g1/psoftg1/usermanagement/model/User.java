package pt.psoft.g1.psoftg1.usermanagement.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import pt.psoft.g1.psoftg1.shared.model.Name;

import java.time.LocalDateTime;

/**
 * Local copy of an account of the lms-authnusers service, which owns the credentials and the roles.
 * Only what the library shows or searches by is kept here.
 */
@Entity
@Table(name = "T_USER")
@EntityListeners(AuditingEntityListener.class)
public class User {
	// database primary key
	@Id
	@GeneratedValue
	@Getter
	@Column(name="USER_ID")
	private Long id;

	/** Id of the account in lms-authnusers. Null until the first authenticated request of a bootstrap user. */
	@Getter
	@Setter
	@Column(name = "AUTH_ID", unique = true)
	private Long authId;

	// optimistic lock concurrency control
	@Version
	private Long version;

	// auditing info
	@CreatedDate
	@Column(nullable = false, updatable = false)
	@Getter
	private LocalDateTime createdAt;

	// auditing info
	@LastModifiedDate
	@Column(nullable = false)
	@Getter
	private LocalDateTime modifiedAt;

	// auditing info
	@CreatedBy
	@Column(nullable = false, updatable = false)
	@Getter
	private String createdBy;

	// auditing info
	@LastModifiedBy
	@Column(nullable = false)
	private String modifiedBy;

	@Setter
	@Column(unique = true, nullable = false)
	@Email
	@Getter
	@NotNull
	@NotBlank
	private String username;

	@Getter
	@Embedded
	private Name name;

	protected User() {
		// for ORM only
	}

	protected User(final String username, final String name) {
		this.username = username;
		setName(name);
	}

	public void setName(String name){
		this.name = new Name(name);
	}
}
