package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.EDeactivationReason;
import com.utn.space.venueaapi.model.ERoles;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ConsumerRepository extends JpaRepository<Consumer,Integer> {
    @Query("SELECT c FROM Consumer c WHERE c.credentials.username = :username")
    Optional<Consumer> findByUsername(@Param("username") String username);

   @Query("SELECT c FROM Consumer c WHERE " +
       "(:firstname IS NULL OR LOWER(c.firstname) LIKE LOWER(CONCAT('%', :firstname, '%'))) AND " +
       "(:lastname IS NULL OR LOWER(c.lastname) LIKE LOWER(CONCAT('%', :lastname, '%'))) AND " +
       "(:email IS NULL OR LOWER(c.email) LIKE LOWER(CONCAT('%', :email, '%'))) AND " +
       "(:phone IS NULL OR c.phone = :phone) AND " +
       "(:username IS NULL OR LOWER(c.credentials.username) LIKE LOWER(CONCAT('%', :username, '%'))) AND " +
       "(:active IS NULL OR c.credentials.isActive = :active) AND " +
       "(:reason IS NULL OR c.credentials.deactivationReason = :reason)")
   Page<Consumer> findAllByFilters(@Param("firstname") String firstname,
                                   @Param("lastname") String lastname,
                                   @Param("email") String email,
                                   @Param("phone") String phone,
                                   @Param("username") String username,
                                   @Param("active") Boolean active,
                                   @Param("reason") EDeactivationReason reason,
                                   Pageable pageable);

    //Usuarios activos con un rol dado (se usa para avisar a todos los admins cuando hay solicitudes de oferente)
    @Query("SELECT c FROM Consumer c WHERE c.credentials.rol = :rol AND c.credentials.isActive = true")
    List<Consumer> findAllActiveByRol(@Param("rol") ERoles rol);

    boolean existsByEmail(String email);
    List<Consumer> findAllByEmailIgnoreCase(String email);
    boolean existsByPhone(String phone);
}
