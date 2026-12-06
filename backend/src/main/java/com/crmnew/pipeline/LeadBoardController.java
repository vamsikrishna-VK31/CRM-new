package com.crmnew.pipeline;

import com.crmnew.contacts.Contact;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/leads")
class LeadBoardController {
    record Move(@NotNull Contact.Stage stage, @NotNull @PositiveOrZero Long version) {}
    private final LeadBoard board;

    LeadBoardController(LeadBoard board) {
        this.board = board;
    }

    @GetMapping("/board")
    LeadBoard.Board board(@RequestParam(defaultValue = "20") int pageSize) {
        return board.read(pageSize);
    }

    @PatchMapping("/{id}/stage")
    LeadBoard.Card move(@PathVariable long id, @Valid @RequestBody Move request) {
        return board.move(id, request.stage(), request.version());
    }
}
