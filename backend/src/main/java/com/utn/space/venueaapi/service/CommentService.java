package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.Comment;
import com.utn.space.venueaapi.model.ECommentDeactivationReason;
import com.utn.space.venueaapi.model.ECommentStatus;
import com.utn.space.venueaapi.model.ENotificationType;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ReservationStatus;
import com.utn.space.venueaapi.model.records.CommentDTO;
import com.utn.space.venueaapi.repository.CommentRepository;
import com.utn.space.venueaapi.repository.ReservationRepository;
import com.utn.space.venueaapi.service.mappers.CommentMapper;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class CommentService {
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    ConsumerService consumerService;
    @Autowired
    SpaceService spaceService;
    @Autowired
    ReservationService reservationService;
    @Autowired
    ReservationRepository reservationRepository;
    @Autowired
    NotificationService notificationService;

    public List<CommentDTO> findAll() {
        return commentRepository.findAllActive()
                .stream()
                .map(CommentMapper::mapToDTO)
                .toList();
    }

    public CommentDTO findById(Integer id) {
        return CommentMapper.mapToDTO(
                commentRepository.findActiveById(id)
                        .orElseThrow(() -> new IdNotFoundException("el comentario", id))
        );
    }

    public void deleteById(Integer id){
        if(!commentRepository.existsById(id)){
            throw new IdNotFoundException("el comentario", id);
        }
        commentRepository.deleteById(id);
    }

    @Transactional
    public void adminDeletion(Integer id){
        if(!commentRepository.existsById(id)){
            throw new IdNotFoundException("el comentario", id);
        }

        Comment comment = commentRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el comentario", id));

        if(!comment.getIsActive()){
            throw new InvalidDataException("El comentario ya se encuentra desactivado.");
        }

        comment.setIsActive(false);
        comment.setDeactivationReason(ECommentDeactivationReason.ADMIN);
        commentRepository.save(comment);

        notificationService.createNotification(
                comment.getConsumer(),
                "Su comentario en el espacio " + comment.getSpace().getNameSpace() + " que decia '" + comment.getDescription() + "' ha sido eliminado por un administrador.",
                ENotificationType.COMMENT_DEACTIVATED,
                comment.getSpace().getIdSpace()
        );
    }

    @Transactional
    public void adminActivation(Integer id){
        if(!commentRepository.existsById(id)){
            throw new IdNotFoundException("el comentario", id);
        }

        Comment comment = commentRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el comentario", id));

        if(comment.getIsActive()){
            throw new InvalidDataException("El comentario ya se encuentra activado.");
        }

        if(comment.getDeactivationReason() == ECommentDeactivationReason.AUTHOR_REQUEST){
            throw new InvalidDataException("No se puede reactivar un comentario eliminado por su autor.");
        }

        comment.setIsActive(true);
        comment.setDeactivationReason(null);
        commentRepository.save(comment);

        notificationService.createNotification(
                comment.getConsumer(),
                "Su comentario en el espacio " + comment.getSpace().getNameSpace() + " que decia '" + comment.getDescription() + "' ha sido reactivado por un administrador.",
                ENotificationType.COMMENT_REACTIVATED,
                comment.getSpace().getIdSpace()
        );
    }

    public void deleteByIdCustomer(Integer id){
        Comment commentToDelete = commentRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el comentario", id));
        //Logica para que un usuario solo elimine comentarios propios
        if(!commentToDelete.getConsumer().getIdConsumer().equals(consumerService.getLoggedConsumerId())){
            throw new AccessDeniedException("No se puede eliminar un comentario que no es propio");
        }
        commentRepository.deleteById(id);
    }

    public void consumerDeletion(Integer id){
        Comment commentToDelete = commentRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el comentario", id));
        if(!commentToDelete.getConsumer().getIdConsumer().equals(consumerService.getLoggedConsumerId())){
            throw new AccessDeniedException("No se puede eliminar un comentario que no es propio");
        }

        if(!commentToDelete.getIsActive()){
            throw new InvalidDataException("El comentario ya se encuentra desactivado.");
        }

        commentToDelete.setIsActive(false);
        commentToDelete.setDeactivationReason(ECommentDeactivationReason.AUTHOR_REQUEST);
        commentRepository.save(commentToDelete);
    }

    private void validarLongitudDescripcion(String description){
        if(description.length() > 250){
            throw new InvalidDataException("La reseña no puede superar los 250 caracteres.");
        }
    }

    public void insertComment(CommentDTO commentDTO){
        if(commentDTO.description().isBlank()){
            throw new InvalidDataException("Por favor ingrese una descripción para su comentario.");
        }

        validarLongitudDescripcion(commentDTO.description());

        if(commentDTO.score() == null || commentDTO.score() < 1 || commentDTO.score() > 5){
            throw new InvalidDataException("La puntuación debe estar entre 1 y 5.");
        }

        Integer currentUserId = consumerService.getLoggedConsumerId(); //Comentamos siempre con el id de quien esta loggeado

        Comment commentToInsert = new Comment(
                null,
                consumerService.findById(currentUserId),
                spaceService.findById(commentDTO.idSpace()),
                commentDTO.description(),
                commentDTO.score(),
                true,
                null,
                java.time.LocalDateTime.now());

        commentRepository.save(commentToInsert);
    }


    public void modifyComment(Integer id, CommentDTO commentDTO){
        if(!commentRepository.existsById(id)){
            throw new IdNotFoundException("el comentario", id);
        }

        if(commentDTO.description().isBlank()){
            throw new InvalidDataException("Por favor ingrese una descripción para su comentario.");
        }

        validarLongitudDescripcion(commentDTO.description());

        Comment existingComment = commentRepository.findById(id)
                .orElseThrow(() -> new IdNotFoundException("el comentario", id));

        if (!Boolean.TRUE.equals(existingComment.getIsActive())) {
            throw new InvalidDataException("No se puede modificar un comentario que no está activo.");
        }

        if(commentDTO.score() == null || commentDTO.score() < 1 || commentDTO.score() > 5){
            throw new InvalidDataException("La puntuación debe estar entre 1 y 5.");
        }

        Integer currentUserId = consumerService.getLoggedConsumerId();

        Comment commentToInsert = new Comment(
                id,
                consumerService.findById(currentUserId),
                spaceService.findById(commentDTO.idSpace()),
                commentDTO.description(),
                commentDTO.score(),
                true,
                null,
                LocalDateTime.now());

        commentRepository.save(commentToInsert);
    }

    public Page<CommentDTO> findAllBySpaceId(Integer spaceId, Byte score, String username, Pageable pageable){
        if(!spaceService.existsByIdIncludingInactive(spaceId)){
            throw new IdNotFoundException("el espacio", spaceId);
        }
        return commentRepository.findPageBySpaceIdSpace(spaceId, score, blankToNull(username), pageable)
                .map(CommentMapper::mapToDTO);
    }

    //El admin ve todos los comentarios del usuario (desactivados y de espacios desactivados incluidos);
    //el resto, solo los comentarios activos de espacios activos
    //active solo lo usa el admin (el resto siempre recibe los activos)
    public Page<CommentDTO> findAllByConsumerId(Integer consumerId, boolean isAdmin, Boolean active, Byte score,
                                                String username, Pageable pageable){
        if(!consumerService.existsById(consumerId)){
            throw new IdNotFoundException("el usuario", consumerId);
        }
        Page<Comment> comments = isAdmin
                ? commentRepository.findAllByConsumerIncludingInactiveSpaces(consumerId, active, score, blankToNull(username), pageable)
                : commentRepository.findAllByConsumerIdConsumer(consumerId, score, blankToNull(username), pageable);
        return comments.map(CommentMapper::mapToDTO);
    }

    private static String blankToNull(String text){
        return (text == null || text.isBlank()) ? null : text.trim();
    }

    public List<CommentDTO> findDeactivatedCommentsBySpaceId(Integer spaceId){
        validateSpaceExists(spaceId);
        List<Comment> commentList = commentRepository.findDeactivatedCommentsForSpace(spaceId);
        return commentList.stream().map(CommentMapper::mapToDTO).toList();
    }

    public List<CommentDTO> findDeactivatedCommentsByConsumerId(Integer consumerId){
        if(!consumerService.existsById(consumerId)){
            throw new IdNotFoundException("el usuario", consumerId);
        }
        List<Comment> commentList = commentRepository.findDeactivatedCommentsForConsumer(consumerId);
        return commentList.stream().map(CommentMapper::mapToDTO).toList();
    }

    public List<CommentDTO> filterByScoreASC() {
        return commentRepository.findAllActiveOrderByScoreAsc()
                .stream()
                .map(CommentMapper::mapToDTO)
                .toList();
    }

    public List<CommentDTO> filterByScoreDESC() {
        return commentRepository.findAllActiveOrderByScoreDesc()
                .stream()
                .map(CommentMapper::mapToDTO)
                .toList();
    }

    public void consumerInsertCommentOnSpace(CommentDTO commentDTO){
        Integer loggedConsumerId = consumerService.getLoggedConsumerId();
        //Averiguamos las reservas del consumer loggeado
        List<Reservation> reservationsForConsumer = reservationService.findByIdConsumer(loggedConsumerId);
        //Filtramos para que queden solo reservas activas, que ademas esten COMPLETED o CONFIRMED
        reservationsForConsumer = reservationsForConsumer.stream()
                .filter(reservation -> reservation.getIsActive() &&
                        (reservation.getStatus().equals(ReservationStatus.COMPLETED) || reservation.getStatus().equals(ReservationStatus.CONFIRMED))).toList();

        //Verificamos que alguna de las reservas fue sobre el espacio que queremos comentar
        if(!reservationsForConsumer.stream().anyMatch(reservation -> reservation.getSpace().getIdSpace().equals(commentDTO.idSpace()))){
            throw new InvalidDataException("Solo puede comentar espacios que haya reservado y cuya reserva se haya completado.");
        }

        //Un usuario solo puede tener un comentario por espacio, los que elimino el mismo no cuentan
        if(commentRepository.existsBlockingCommentOnSpace(loggedConsumerId, commentDTO.idSpace())){
            throw new InvalidDataException("Ya realizó un comentario en este espacio.");
        }

        insertComment(commentDTO);
    }

    public void consumerModifyCommentOnSpace(Integer id,CommentDTO commentDTO){
        Comment existingComment = commentRepository.findById(id)
                .orElseThrow(() -> new IdNotFoundException("el comentario", id));
        if(!existingComment.getConsumer().getIdConsumer().equals(consumerService.getLoggedConsumerId())){
            throw new AccessDeniedException("No se puede modificar un comentario que no es propio");
        }

        modifyComment(id,commentDTO);
    }

    public boolean hasCommentOnSpace(Integer spaceId) {
        validateSpaceExists(spaceId);
        Integer consumerId = consumerService.getLoggedConsumerId();

        return commentRepository.existsBlockingCommentOnSpace(consumerId, spaceId);
    }

    // Si tiene uno publicado es ACTIVE; si no, y alguno de los que bloquean está desactivado, lo desactivó un admin (MODERATED)
    public ECommentStatus getCommentStatusOnSpace(Integer spaceId) {
        validateSpaceExists(spaceId);
        Integer consumerId = consumerService.getLoggedConsumerId();

        if (commentRepository.existsActiveCommentOnSpace(consumerId, spaceId)) {
            return ECommentStatus.ACTIVE;
        }
        if (commentRepository.existsBlockingCommentOnSpace(consumerId, spaceId)) {
            return ECommentStatus.MODERATED;
        }
        return ECommentStatus.NONE;
    }

    public boolean canCommentOnSpace(Integer spaceId) {
        validateSpaceExists(spaceId);
        Integer consumerId = consumerService.getLoggedConsumerId();

        return reservationRepository.existsActiveReservationByConsumerAndSpaceAndStatusIn(
                consumerId,
                spaceId,
                List.of(ReservationStatus.COMPLETED, ReservationStatus.CONFIRMED)
        );
    }

    private void validateSpaceExists(Integer spaceId) {
        if (!spaceService.existsByIdIncludingInactive(spaceId)) {
            throw new IdNotFoundException(
                    "No se encontró el espacio: ", spaceId
            );
        }
    }
}