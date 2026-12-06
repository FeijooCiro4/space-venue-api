package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.NameNotFoundException;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.EDeactivationReason;
import com.utn.space.venueaapi.model.Credential;
import com.utn.space.venueaapi.model.records.ConsumerFilterDTO;
import com.utn.space.venueaapi.repository.ConsumerRepository;
import lombok.AllArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@AllArgsConstructor
@Service
public class ConsumerService {
    @Autowired
    private final ConsumerRepository consumerRepository;


    public Boolean existsById(Integer id){
        return consumerRepository.existsById(id);
    }

    public List<Consumer> findAll(){
        return consumerRepository.findAll();
    }

    public Consumer findById(Integer id){
        return consumerRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el usuario",id));
    }
    public Consumer findByUsername(String username){
        return consumerRepository.findByUsername(username).orElseThrow(() -> new NameNotFoundException("No hay usuarios con ese nombre de usuario."));
    }

    public Consumer findByCredentialsUsername(String username){
        return consumerRepository.findByUsername(username).orElseThrow(() -> new NameNotFoundException("No se encontró el usuario buscado."));
    }

    //active filtra por estado de la cuenta y reason por motivo de baja (ambos opcionales)
    public Page<Consumer> findAllByfields(ConsumerFilterDTO consumerFilterDTO, Boolean active, EDeactivationReason reason,
                                          Pageable pageable){
        return consumerRepository.findAllByFilters(
                consumerFilterDTO.firstname(),
                consumerFilterDTO.lastname(),
                consumerFilterDTO.email(),
                consumerFilterDTO.phone(),
                consumerFilterDTO.username(),
                active,
                reason,
                pageable);
    }

    public Boolean existByEmail(String email){
        return consumerRepository.existsByEmail(email);
    }

    public Boolean existsByPhone(String phone){
        return consumerRepository.existsByPhone(phone);
    }

    public Consumer saveConsumer(Consumer consumer) {
        return consumerRepository.saveAndFlush(consumer);
    }

    public void deleteById(Integer id){
        if(!existsById(id)){
            throw new IdNotFoundException("el usuario",id);
        }
        consumerRepository.deleteById(id);
    }
    
    public void updateUser(Consumer consumer) throws IdNotFoundException{
        if(consumerRepository.existsById(consumer.getIdConsumer())){
            consumerRepository.save(consumer);
        }
        else {
            throw new IdNotFoundException("el usuario", consumer.getIdConsumer());
        }
    }

    public Integer getLoggedConsumerId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new IllegalStateException("No hay un usuario autenticado");
        }

        String username = auth.getName();
        Consumer consumer = findByCredentialsUsername(username);
        return consumer.getIdConsumer();
    }
    //Permite al admin reactivar una cuenta. Sus espacios vuelven a verse solos (ver Space.isOwnerAvailable);
    //las reservas canceladas en la baja no se reviven.
    //Las bajas se hacen con AccountClosureService, que además cierra las reservas
    @Transactional
    public void reactivate(Integer id) {
        Consumer consumer = findById(id);

        Credential credential = consumer.getCredentials();
        if (credential == null) {
            throw new NameNotFoundException("No se encontraron credenciales para este usuario.");
        }

        credential.setIsActive(true);
        credential.setDeactivationReason(null);
        consumerRepository.save(consumer);
    }
}
