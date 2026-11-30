(() => {
    "use strict";

    // https://github.com/woltapp/blurhash/blob/master/Algorithm.md
    const alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";

    function fromBase83(hash, start, length) {
        let value = 0;
        for (let index = start; index < start + length; index++) {
            value = value * 83 + alphabet.indexOf(hash[index]);
        }
        return value;
    }

    function toLinear(byte) {
        const srgb = byte / 255;
        return srgb <= 0.04045 ? srgb / 12.92 : ((srgb + 0.055) / 1.055) ** 2.4;
    }

    function toSrgb(value) {
        const linear = Math.max(0, Math.min(value, 1));
        const srgb = linear <= 0.0031308 ? 12.92 * linear : 1.055 * linear ** (1 / 2.4) - 0.055;
        return Math.round(srgb * 255);
    }

    function decodeComponents(hash) {
        if (hash.length < 6 || hash.length > 166 || [...hash].some(character => !alphabet.includes(character))) {
            return null;
        }
        const size = fromBase83(hash, 0, 1);
        const columns = size % 9 + 1;
        const rows = Math.floor(size / 9) + 1;
        const count = columns * rows;
        if (size > 80 || hash.length !== 4 + 2 * count) {
            return null;
        }
        const average = fromBase83(hash, 2, 4);
        if (average > 0xffffff) {
            return null;
        }
        const colors = [[toLinear(average >> 16), toLinear((average >> 8) & 255), toLinear(average & 255)]];
        const maximum = (fromBase83(hash, 1, 1) + 1) / 166;
        for (let index = 1; index < count; index++) {
            const value = fromBase83(hash, 4 + 2 * index, 2);
            if (value >= 19 ** 3) {
                return null;
            }
            colors.push([Math.floor(value / 361), Math.floor(value / 19) % 19, value % 19].map(channel => {
                const signed = (channel - 9) / 9;
                return signed * Math.abs(signed) * maximum;
            }));
        }
        return {columns, rows, colors};
    }

    function cosineWeights(pixels, components) {
        return Array.from({length: pixels}, (_, pixel) =>
            Array.from({length: components}, (_, component) => Math.cos(Math.PI * pixel * component / pixels)));
    }

    function drawPreview(canvas) {
        const decoded = decodeComponents(canvas.dataset.blurhash);
        const context = canvas.getContext("2d");
        if (!decoded || !context) {
            return;
        }

        const {columns, rows, colors} = decoded;
        const {width, height} = canvas;
        const bitmap = context.createImageData(width, height);
        const horizontal = cosineWeights(width, columns);
        const vertical = cosineWeights(height, rows);
        for (let y = 0; y < height; y++) {
            for (let x = 0; x < width; x++) {
                let red = 0;
                let green = 0;
                let blue = 0;
                for (let row = 0; row < rows; row++) {
                    for (let column = 0; column < columns; column++) {
                        const weight = horizontal[x][column] * vertical[y][row];
                        const color = colors[row * columns + column];
                        red += color[0] * weight;
                        green += color[1] * weight;
                        blue += color[2] * weight;
                    }
                }
                const pixel = 4 * (y * width + x);
                bitmap.data[pixel] = toSrgb(red);
                bitmap.data[pixel + 1] = toSrgb(green);
                bitmap.data[pixel + 2] = toSrgb(blue);
                bitmap.data[pixel + 3] = 255;
            }
        }
        context.putImageData(bitmap, 0, 0);
        canvas.hidden = false;
    }

    document.querySelectorAll(".post-blurhashes canvas[data-blurhash]").forEach(drawPreview);
})();
