package wrklabs.chess.ui

import wrklabs.chess.R
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.Piece
import wrklabs.chess.model.PieceType
import wrklabs.chess.settings.PieceSet

/** The set in use. Snapshot state, so boards drawn with it redraw when it changes in Settings. */
val currentPieceSet = androidx.compose.runtime.mutableStateOf(PieceSet.CBURNETT)

fun pieceDrawableRes(piece: Piece, set: PieceSet = currentPieceSet.value): Int {
    val w = piece.color == PieceColor.WHITE
    return when (set) {
        PieceSet.CBURNETT -> when (piece.type) {
            PieceType.PAWN -> if (w) R.drawable.ic_chess_w_pawn else R.drawable.ic_chess_b_pawn
            PieceType.KNIGHT -> if (w) R.drawable.ic_chess_w_knight else R.drawable.ic_chess_b_knight
            PieceType.BISHOP -> if (w) R.drawable.ic_chess_w_bishop else R.drawable.ic_chess_b_bishop
            PieceType.ROOK -> if (w) R.drawable.ic_chess_w_rook else R.drawable.ic_chess_b_rook
            PieceType.QUEEN -> if (w) R.drawable.ic_chess_w_queen else R.drawable.ic_chess_b_queen
            PieceType.KING -> if (w) R.drawable.ic_chess_w_king else R.drawable.ic_chess_b_king
        }
        // The app's own set (desktop's tools/pieces.py writes it): flat, geometric pieces, a crown for a king.
        PieceSet.WRKLABS -> when (piece.type) {
            PieceType.PAWN -> if (w) R.drawable.ic_piece_w_pawn else R.drawable.ic_piece_b_pawn
            PieceType.KNIGHT -> if (w) R.drawable.ic_piece_w_knight else R.drawable.ic_piece_b_knight
            PieceType.BISHOP -> if (w) R.drawable.ic_piece_w_bishop else R.drawable.ic_piece_b_bishop
            PieceType.ROOK -> if (w) R.drawable.ic_piece_w_rook else R.drawable.ic_piece_b_rook
            PieceType.QUEEN -> if (w) R.drawable.ic_piece_w_queen else R.drawable.ic_piece_b_queen
            PieceType.KING -> if (w) R.drawable.ic_piece_w_king else R.drawable.ic_piece_b_king
        }
    }
}
