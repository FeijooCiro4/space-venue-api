package com.utn.space.venueaapi.service.mappers;

import com.utn.space.venueaapi.model.ESpaceDeactivationReason;
import com.utn.space.venueaapi.model.Space;
import com.utn.space.venueaapi.model.SpaceImage;
import com.utn.space.venueaapi.model.records.SpaceResponseDTO;
import com.utn.space.venueaapi.model.records.SpaceImageResponseDTO;
import java.util.List;

public final class PublicSpaceMapper {
    private PublicSpaceMapper() {}

    public static SpaceResponseDTO toDto(Space space) {
        if (space == null) return null;
        var owner = space.getConsumerOwner();
        var location = space.getLocation();
        return new SpaceResponseDTO(space.getIdSpace(),
                owner == null ? null : new SpaceResponseDTO.PublicOwner(owner.getIdConsumer(), owner.getFirstname(), owner.getLastname()),
                location == null ? null : new SpaceResponseDTO.PublicLocation(location.getIdLocation(), location.getLongitude(), location.getLatitude()),
                space.getFloor(), space.getNameSpace(), space.getDescription(), space.getBasePrice(), space.getPublicationDate(),
                space.getBufferTime(), space.getMinReservationHours(), space.getMaxReservationHours(),
                space.getOpeningTime(), space.getClosingTime(),
                space.getRating(), space.getCommentCount() == null ? 0 : space.getCommentCount(),
                space.getIsActive(), isDeletedByOwner(space),
                deactivationReason(space),
                space.isOwnerPaymentReady(),
                space.getServices() == null ? List.of() : space.getServices().stream()
                        .map(item -> new SpaceResponseDTO.PublicService(item.getId(), item.getDescription(), item.getPrice(), item.getIsActive(), item.getMaxQuantity()))
                        .toList(),
                space.getMinCapacity(), space.getMaxCapacity());
    }

    //Los espacios eliminados por el dueño antes de que existiera el motivo solo tienen deletedByOwner
    //Este tipo de arreglo existe para que no se rompan los espacios ya creados cuando se purge la BDD se podrían ir sacando
    private static ESpaceDeactivationReason deactivationReason(Space space) {
        if (Boolean.TRUE.equals(space.getIsActive())) return null;
        if (space.getDeactivationReason() != null) return space.getDeactivationReason();
        if (Boolean.TRUE.equals(space.getDeletedByOwner())) return ESpaceDeactivationReason.OWNER_DELETED;
        return null;
    }

    private static boolean isDeletedByOwner(Space space) {
        return space.getDeactivationReason() != ESpaceDeactivationReason.OWNER_PAUSED
                && (Boolean.TRUE.equals(space.getDeletedByOwner())
                || space.getDeactivationReason() == ESpaceDeactivationReason.OWNER_DELETED);
    }

    public static SpaceImageResponseDTO toDto(SpaceImage image) {
        return new SpaceImageResponseDTO(image.getIdSpaceImages(), toDto(image.getSpace()),
                image.getFileName(), image.getUrlImage(), image.getDateSend());
    }
}
