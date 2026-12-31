"""old_fault.py <work-queue.c> <out>: the same queue with the fault dit/200 mended, for its test. Only the threads that have a part leave the
barrier, so the next job can be published while another still holds this one's number."""
import sys
s = open(sys.argv[1], encoding="utf8").read()
def once(a, b):
    global s
    assert s.count(a) == 1, a
    s = s.replace(a, b)
once("        atomic_fetch_sub_explicit(&q->barrier, 1, memory_order_release);\n", "")
once("            q->func(&me->th, n, id, q->data);\n", "            q->func(&me->th, n, id, q->data);\n            atomic_fetch_sub_explicit(&q->barrier, 1, memory_order_release);\n")
once("atomic_store_explicit(&q->barrier, q->n_workers, memory_order_relaxed);", "atomic_store_explicit(&q->barrier, n - 1, memory_order_relaxed);")
open(sys.argv[2], "w", encoding="utf8", newline="\n").write(s)
