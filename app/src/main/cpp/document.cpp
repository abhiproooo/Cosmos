#include "document.h"

#include <utility>

namespace cosmos {

Document::Document() {
    Layer layer;
    layer.id = newId();
    layers.push_back(std::move(layer));
}

Layer& Document::activeLayer() {
    if (activeLayerIndex < 0 ||
        activeLayerIndex >= static_cast<int>(layers.size())) {
        activeLayerIndex = 0;
    }
    return layers[static_cast<size_t>(activeLayerIndex)];
}

const Layer& Document::activeLayer() const {
    const int index = (activeLayerIndex >= 0 &&
                       activeLayerIndex < static_cast<int>(layers.size()))
                          ? activeLayerIndex
                          : 0;
    return layers[static_cast<size_t>(index)];
}

Snapshot Document::capture() const {
    Snapshot snapshot;
    snapshot.layers = layers;
    snapshot.activeLayer = activeLayerIndex;
    return snapshot;
}

void Document::restore(const Snapshot& snapshot) {
    layers = snapshot.layers;
    activeLayerIndex = snapshot.activeLayer;
}

void Document::beginEdit() {
    undo_.push_back(capture());
    if (static_cast<int>(undo_.size()) > kMaxUndo) {
        undo_.erase(undo_.begin());
    }
    redo_.clear();
}

bool Document::undo() {
    if (undo_.empty()) {
        return false;
    }
    redo_.push_back(capture());
    restore(undo_.back());
    undo_.pop_back();
    return true;
}

bool Document::redo() {
    if (redo_.empty()) {
        return false;
    }
    undo_.push_back(capture());
    restore(redo_.back());
    redo_.pop_back();
    return true;
}

void Document::clearAll() {
    beginEdit();
    layers.clear();
    Layer layer;
    layer.id = newId();
    layers.push_back(std::move(layer));
    activeLayerIndex = 0;
}

}  // namespace cosmos
