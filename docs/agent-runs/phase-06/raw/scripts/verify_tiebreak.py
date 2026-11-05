"""Independent derivation of the LabelPropagationTieBreak fixed points.

Written from the rule as documented, NOT by reading the harness's output and not by
importing its code. Adjacency transcribed by hand from the fixture:

    m      -> a, bridge
    a      -> m
    z      -> b, bridge
    b      -> z
    bridge -> m, z
"""

ADJACENCY = {
    "m": ["a", "bridge"],
    "a": ["m"],
    "z": ["b", "bridge"],
    "b": ["z"],
    "bridge": ["m", "z"],
}


def support(node, labels):
    """support(n, L) = (1 if L == label(n) else 0) + |{u in N(n) : label(u) == L}|"""
    scores = {}
    for neighbour in ADJACENCY[node]:
        label = labels[neighbour]
        scores[label] = scores.get(label, 0) + 1
    own = labels[node]
    scores[own] = scores.get(own, 0) + 1
    return scores


def one_round(labels, min_wins):
    """Synchronous round: each node takes the label with the most support."""
    out = {}
    for node in ADJACENCY:
        scores = support(node, labels)
        top = max(scores.values())
        candidates = [label for label, value in scores.items() if value == top]
        out[node] = min(candidates) if min_wins else max(candidates)
    return out


def settle(min_wins):
    labels = {node: node for node in ADJACENCY}
    for _ in range(32):
        nxt = one_round(labels, min_wins)
        if nxt == labels:
            return labels
        labels = nxt
    return labels


if __name__ == "__main__":
    initial = {node: node for node in ADJACENCY}

    print("=== round-1 support vectors ===")
    for node in sorted(ADJACENCY):
        print(f"  {node:7s} -> {support(node, initial)}")

    print("\n=== after one round ===")
    small = one_round(initial, True)
    large = one_round(initial, False)
    print(f"  smallest: {dict(sorted(small.items()))}")
    print(f"  largest : {dict(sorted(large.items()))}")

    print("\n=== fixed points ===")
    sf = settle(True)
    lf = settle(False)
    print(f"  smallest: {dict(sorted(sf.items()))}")
    print(f"  largest : {dict(sorted(lf.items()))}")
    print(f"  differ  : {sf != lf}")
