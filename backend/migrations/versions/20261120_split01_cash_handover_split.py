"""A cash handover can be split into parts (e.g. part bank deposit, part cash to the office): one `cash_handover` row
per part, each with its own method, account, reference and evidence, verified on its own. The parts share
`split_id` and carry the whole handover's amount in `split_total` (both null on handovers that are not split). The
full-balance check looks at the whole split once. Existing rows are untouched.

Customer payments no longer need a transaction reference for bank and mobile money (the client asks for none):
`ck_customer_payment_reference` is dropped. The unique (tenant, method, reference) still applies to references given.

Revision ID: split01
Revises: visit01
Create Date: 2026-11-20 16:00:00.000000

"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "split01"
down_revision: str | Sequence[str] | None = "visit01"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("cash_handover", sa.Column("split_id", postgresql.UUID(as_uuid=True), nullable=True))
    op.add_column("cash_handover", sa.Column("split_total", sa.Numeric(18, 4), nullable=True))
    op.create_index("ix_cash_handover_split_id", "cash_handover", ["split_id"])
    op.execute("ALTER TABLE customer_payment DROP CONSTRAINT IF EXISTS ck_customer_payment_reference")


def downgrade() -> None:
    # Payments recorded without a reference meanwhile keep none: the check is restored only for new rows.
    op.execute("ALTER TABLE customer_payment DROP CONSTRAINT IF EXISTS ck_customer_payment_reference")
    op.execute(
        "ALTER TABLE customer_payment ADD CONSTRAINT ck_customer_payment_reference "
        "CHECK (method = 'CASH' OR reference IS NOT NULL) NOT VALID"
    )
    op.drop_index("ix_cash_handover_split_id", table_name="cash_handover")
    op.drop_column("cash_handover", "split_total")
    op.drop_column("cash_handover", "split_id")
