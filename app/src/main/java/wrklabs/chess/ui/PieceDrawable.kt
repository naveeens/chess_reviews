package wrklabs.chess.ui

import wrklabs.chess.R
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.Piece
import wrklabs.chess.model.PieceType

/** The app's own pieces: flat and geometric, a crown for a king. */
fun pieceDrawableRes(piece: Piece): Int {
    val w = piece.color == PieceColor.WHITE
    return when (piece.type) {
        PieceType.PAWN -> if (w) R.drawable.ic_piece_w_pawn else R.drawable.ic_piece_b_pawn
        PieceType.KNIGHT -> if (w) R.drawable.ic_piece_w_knight else R.drawable.ic_piece_b_knight
        PieceType.BISHOP -> if (w) R.drawable.ic_piece_w_bishop else R.drawable.ic_piece_b_bishop
        PieceType.ROOK -> if (w) R.drawable.ic_piece_w_rook else R.drawable.ic_piece_b_rook
        PieceType.QUEEN -> if (w) R.drawable.ic_piece_w_queen else R.drawable.ic_piece_b_queen
        PieceType.KING -> if (w) R.drawable.ic_piece_w_king else R.drawable.ic_piece_b_king
    }
}
