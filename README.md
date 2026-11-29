# UTL-X - Universal Transformation Language Extended

**An open-source, format-agnostic functional transformation language for data transformation.**

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL%20v3-blue.svg)](LICENSE.md)
[![Version](https://img.shields.io/badge/version-1.4.5-green)](https://github.com/grauwen/utl-x/releases)
[![Website](https://img.shields.io/badge/website-utlx.dev-blue)](https://utlx.dev)
[![Documentation](https://img.shields.io/badge/docs-utlx--lang.org-brightgreen)](https://utlx-lang.org)
[![GitHub stars](https://img.shields.io/github/stars/grauwen/utl-x)](https://github.com/grauwen/utl-x)

## Overview

UTL-X is a modern data transformation language that works with message data formats: XML, JSON, CSV, YAML, OData. Write your transformation logic once, and apply it to any supported format. 

UTL-X also supports meta data transformation across schema formats: XSD, JSCH (JSON Schema), Avro, Protobuf, OSCH (OData/EDMX), and TSCH (Frictionless Table Schema).

## Why UTL-X?

- 🔄 **Format Agnostic** - One transformation works with XML, JSON, CSV, YAML, OData
- 🎯 **jq-like CLI** - `utlx -e '.name' -r` with dot shorthand and raw output
- 💪 **650+ Stdlib Functions** - String, array, math, date, XML, CSV, encoding, financial, and more
- 🎯 **Functional & Declarative** - Clean, maintainable transformation logic
- 💪 **Strongly Typed** - Catch errors at compile time
- 🔓 **Open Source** - AGPL-3.0, truly free and community-driven
- 🚀 **Multiple Runtimes** - JVM and GraalVM native binary

## Quick Example

### Transform XML to JSON

**Input XML** (`order.xml`):
```xml
<?xml version="1.0"?>
<Order id="ORD-2025-001" date="2025-10-09">
  <Customer>
    <Name>Alice Johnson</Name>
    <Email>alice@example.com</Email>
  </Customer>
  <Items>
    <Item sku="WIDGET-A" quantity="2" price="29.99"/>
    <Item sku="GADGET-B" quantity="1" price="149.99"/>
  </Items>
</Order>
```

**Transformation** (`order-to-invoice.utlx`):
```utlx
%utlx 1.0
input xml
output json
---
{
  invoice: {
    id: "INV-" + $input.Order.@id,
    date: $input.Order.@date,
    
    customer: {
      name: $input.Order.Customer.Name,
      email: $input.Order.Customer.Email
    },
    
    items: $input.Order.Items.Item |> map(item => {
      sku: item.@sku,
      quantity: parseNumber(item.@quantity),
      unitPrice: parseNumber(item.@price),
      total: parseNumber(item.@quantity) * parseNumber(item.@price)
    }),
    
    summary: {
      itemCount: count($input.Order.Items.Item),
      subtotal: sum($input.Order.Items.Item |> map(item =>
        parseNumber(item.@quantity) * parseNumber(item.@price)
      )),
      tax: sum($input.Order.Items.Item |> map(item =>
        parseNumber(item.@quantity) * parseNumber(item.@price)
      )) * 0.08,
      grandTotal: sum($input.Order.Items.Item |> map(item =>
        parseNumber(item.@quantity) * parseNumber(item.@price)
      )) * 1.08
    }
  }
}
```

**Run:**
```bash
utlx transform order-to-invoice.utlx order.xml
```

**Output JSON:**
```json
{
  "invoice": {
    "id": "INV-ORD-2025-001",
    "date": "2025-10-09",
    "customer": {
      "name": "Alice Johnson",
      "email": "alice@example.com"
    },
    "items": [
      {
        "sku": "WIDGET-A",
        "quantity": 2,
        "unitPrice": 29.99,
        "total": 59.98
      },
      {
        "sku": "GADGET-B",
        "quantity": 1,
        "unitPrice": 149.99,
        "total": 149.99
      }
    ],
    "summary": {
      "itemCount": 2,
      "subtotal": 209.97,
      "tax": 16.7976,
      "grandTotal": 226.7676
    }
  }
}
```

### The Same Transformation Works with JSON Input!

**Input JSON** (`order.json`):
```json
{
  "Order": {
    "id": "ORD-2025-001",
    "date": "2025-10-09",
    "Customer": {
      "Name": "Alice Johnson",
      "Email": "alice@example.com"
    },
    "Items": {
      "Item": [
        {"sku": "WIDGET-A", "quantity": 2, "price": 29.99},
        {"sku": "GADGET-B", "quantity": 1, "price": 149.99}
      ]
    }
  }
}
```

Just change the input format:
```utlx
%utlx 1.0
input json    // Changed from xml to json
output json
---
// Same transformation code works!
```

**That's the power of format-agnostic transformation.**

## More Examples

### Aggregate and Group Data

```utlx
%utlx 1.0
input json
output json
---
{
  byCategory: $input.products
    |> groupBy(product => product.category)
    |> map(group => {
         category: group.key,
         count: count(group.value),
         avgPrice: avg(group.value |> map(p => p.price)),
         totalValue: sum(group.value |> map(p => p.price))
       })
    |> sortBy(item => -item.totalValue)
}
```

### Filter and Transform

```utlx
%utlx 1.0
input json
output json
---
{
  premiumCustomers: $input.customers
    |> filter(c => c.totalSpent > 10000 && c.active == true)
    |> sortBy(c => -c.totalSpent)
    |> take(10)
    |> map(c => {
         name: c.name,
         email: c.email,
         lifetimeValue: c.totalSpent,
         since: c.memberSince
       })
}
```

### Join Multiple Data Sources

```utlx
%utlx 1.0
input: orders json, customers json, products json
output json
---
{
  enrichedOrders: $orders |> map(order => {
    let customer = $customers
      |> filter(c => c.id == order.customerId)
      |> first(),
    let product = $products
      |> filter(p => p.id == order.productId)
      |> first()

    {
      orderId: order.id,
      customerName: customer.name,
      productName: product.name,
      total: order.quantity * product.price
    }
  })
}
```

**Note:** Multiple named inputs use `$` prefix to access each input. This separates concerns: the transformation logic uses `$orders`, `$customers`, `$products`, while file paths are specified via CLI `--input` flags.

## Installation

### macOS (Homebrew)

```bash
brew tap grauwen/utlx
brew install utlx

# Or universal installer
curl -fsSL https://utl-x.dev/install.sh | bash
```

### Windows (Chocolatey)

```powershell
choco install utlx
```

Available on the [Chocolatey community repository](https://community.chocolatey.org/packages/utlx).

### Linux

**Direct download (any distro):**
```bash
curl -L https://github.com/grauwen/utl-x/releases/download/v1.4.5/utlx-linux-x64.bin -o utlx
chmod +x utlx
sudo mv utlx /usr/local/bin/
```

**Homebrew (if installed):**
```bash
brew tap grauwen/utlx
brew install utlx
```

**Ubuntu/Debian (.deb):** Coming soon
**Fedora/RHEL (.rpm):** Coming soon

### Download Pre-Built Binaries

Native binaries (no JVM required) are available from [GitHub Releases](https://github.com/grauwen/utl-x/releases/tag/v1.4.5):

| Platform | Binary |
|----------|--------|
| macOS (Apple Silicon) | `utlx-macos-arm64.bin` |
| Linux (x64) | `utlx-linux-x64.bin` |
| Windows (x64) | `utlx-windows-x64.exe` |

### Building from Source

If you prefer to build from source (requires JDK 17+):

```bash
git clone https://github.com/grauwen/utl-x.git
cd utl-x
./gradlew :modules:cli:jar
```

Run using the wrapper scripts:

```bash
./utlx --version                                   # verify
./utlx transform script.utlx input.xml             # transform
cat data.xml | ./utlx                               # instant format conversion
```

Windows: use `utlx.bat` or `.\utlx.ps1` instead of `./utlx`.

The wrapper scripts locate and run the most recently built JAR in `modules/cli/build/libs/`
(`cli-*.jar`), so they keep working across version bumps.

### Verify Installation

```bash
utlx --version
# UTL-X CLI v1.4.5
```

## Quick Start

### 1. Create Your First Transformation

Create `hello.utlx`:
```utlx
%utlx 1.0
input json
output json
---
{
  greeting: "Hello, " + $input.name + "!",
  timestamp: formatDate(now(), "yyyy-MM-dd HH:mm:ss")
}
```

### 2. Create Input Data

Create `$input.json`:
```json
{"name": "World"}
```

### 3. Run Transformation

```bash
utlx transform hello.utlx $input.json
```

Output:
```json
{
  "greeting": "Hello, World!",
  "timestamp": "2025-10-09 14:30:00"
}
```

### 4. Save Output to File

```bash
utlx transform hello.utlx $input.json -o output.json
```

### 5. Instant Format Conversion (No Script Needed)

UTL-X can convert between formats with zero ceremony -- just pipe your data:

```bash
# XML to JSON (auto-detected)
cat data.xml | utlx

# JSON to XML (auto-detected)
cat data.json | utlx

# CSV to JSON (auto-detected)
cat data.csv | utlx

# Override the default with --to
cat data.xml | utlx --to yaml

# Explicit input and output formats
cat data.csv | utlx --from csv --to xml
```

**How it works:** When no script file is provided, UTL-X performs an identity (passthrough) transform with smart format detection. XML and JSON automatically flip to each other (the most common conversion); CSV and YAML default to JSON output. Use `--to` to override.

### 6. Inline Expressions — Like jq (`-e` / `-r`)

Extract, transform, and query data without writing a script file:

```bash
# Extract a field (like jq)
echo '{"name":"Alice","age":30}' | utlx -e '.name'
# "Alice"

# Raw output — strip quotes for shell scripting (-r)
echo '{"name":"Alice"}' | utlx -e '.name' -r
# Alice

# Use in shell variables
NAME=$(echo '{"name":"Alice"}' | utlx -e '.name' -r)

# Filter arrays
cat orders.json | utlx -e '. |> filter(o => o.status == "active")'

# Aggregate
cat sales.json | utlx -e '{total: sum(. |> map(s => s.amount)), count: count(.)}'

# String functions
echo '{"name":"alice"}' | utlx -e 'upper(.name)' -r
# ALICE

# Extract from XML, output as JSON
cat data.xml | utlx -e '.Orders.Order |> map(o => {id: o.@id, total: o.Total})'
```

In `-e` mode, `.` is shorthand for `$input` — just like jq. Output defaults to JSON.

## Key Features

### Format Agnostic
```utlx
// Same transformation works with XML, JSON, CSV, YAML
%utlx 1.0
input auto      // Auto-detect format
output json
---
{
  result: $input.data |> map(item => transform(item))
}
```

### Functional Programming
```utlx
$input.items
  |> filter(item => item.price > 100)
  |> map(item => {
       name: item.name,
       discounted: item.price * 0.9
     })
  |> sortBy(item => -item.discounted)
  |> take(10)
```

### Pattern Matching
```utlx
match order.status {
  "pending" => {
    message: "Awaiting Processing",
    priority: "high"
  },
  "shipped" => {
    message: "In Transit",
    priority: "medium"
  },
  "delivered" => {
    message: "Completed",
    priority: "low"
  },
  _ => {
    message: "Unknown",
    priority: "urgent"
  }
}
```

### Strong Typing
```utlx
function calculateTax(amount: Number, rate: Number): Number {
  amount * rate
}

// Type error caught at compile time:
// calculateTax("100", 0.08)  ❌ Error: String not assignable to Number
```

## Use Cases

| Use Case | Description |
|----------|-------------|
| **API Integration** | Transform REST API responses between formats |
| **Data Migration** | Convert legacy XML data to modern JSON |
| **ETL Pipelines** | Extract, transform, load data in any format |
| **Message Transformation** | Transform messages between different systems |
| **Configuration Management** | Convert between config formats (XML ↔ JSON ↔ YAML) |
| **Report Generation** | Transform data into report formats |
| **Schema transformation** | Transform schemas between XSD, JSCH (JSON Schema), Avro, Protobuf, OSCH (OData/EDMX), TSCH (Table Schema) |

## Comparison

### vs XSLT
- ✅ Works with **multiple formats**, not just XML
- ✅ **Modern syntax** - more concise and readable
- ✅ **Functional programming** features (map, filter, reduce)
- ✅ **Multiple runtimes** (JVM and GraalVM native binary)

### vs DataWeave
- ✅ **Open source** (AGPL-3.0) - no vendor lock-in
- ✅ **Community-driven** governance
- ✅ **Free to use** - no licensing costs
- ✅ Similar capabilities but truly open

### vs Custom Code
- ✅ **Declarative** - describe what, not how
- ✅ **Built-in parsers** for XML, JSON, CSV, YAML, OData
- ✅ **Type-safe** transformations
- ✅ **Optimized** performance

## Language Highlights

### Rich Standard Library

```utlx
// String functions
upper("hello")              // "HELLO"
split("a,b,c", ",")        // ["a", "b", "c"]
substring("hello", 0, 3)   // "hel"

// Array functions
map([1,2,3], n => n * 2)   // [2, 4, 6]
filter([1,2,3], n => n > 1) // [2, 3]
sum([1, 2, 3])             // 6

// Date functions
now()                       // Current date/time
formatDate(now(), "yyyy-MM-dd")
addDays(now(), 7)          // 7 days from now

// Math functions
round(3.7)                 // 4
max([1, 5, 3])            // 5
```

### Pattern Matching

```utlx
match order.status {
  "pending" => "Awaiting Processing",
  "shipped" => "In Transit",
  "delivered" => "Completed",
  _ => "Unknown"
}
```

### Safe Navigation

```utlx
// Safely access nested properties
input.customer?.address?.city ?? "Unknown"

// No more null pointer errors!
```

### Powerful Expressions

```utlx
{
  // Conditional logic
  discount: if (customer.type == "VIP") 
              total * 0.20 
            else if (total > 1000) 
              total * 0.10 
            else 
              0,
  
  // Calculations
  tax: total * 0.08,

  // Aggregations
  orderTotal: sum(items |> map(item => item.quantity * item.price))
}
```

## Documentation

📚 Full documentation and the book are hosted at **[utlx-lang.org](https://utlx-lang.org)**.

- 📖 **[Getting Started](https://utlx-lang.org/guide/ch04-getting-started)** - Installation and basics
- 📚 **[Language Fundamentals](https://utlx-lang.org/guide/ch08-language-fundamentals)** - Complete language reference
- 💡 **[Case Studies & Recipes](https://utlx-lang.org/guide/ch47-case-studies)** - Real-world transformation examples
- 📊 **[Standard Library Reference](https://utlx-lang.org/reference/stdlib)** - All 650+ functions

## Community & Support

- 💬 **[GitHub Discussions](https://github.com/grauwen/utl-x/discussions)** - Ask questions, share ideas
- 🐛 **[Issue Tracker](https://github.com/grauwen/utl-x/issues)** - Report bugs, request features
- 📧 **Email**: [support@utl-x.dev](mailto:support@utl-x.dev)

## Contributing

We welcome contributions! See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines.

Quick ways to contribute:
- 🐛 Report bugs and issues
- 💡 Suggest new features
- 📖 Improve documentation
- 💻 Submit pull requests
- ⭐ [Star the repository](https://github.com/grauwen/utl-x)

All contributors must agree to the [AGPL-3.0 license](LICENSE.md) terms.

## Project Status

**Current Version**: 1.4.5

### What's in 1.4.5

**Two behaviour changes to read before upgrading.** Both are breaking in the strict sense; the
version number is capped at 1.4.x deliberately, so it does not warn you and this does.

- **`findIndex` and `findLastIndex` answer `null`, not `-1`,** when nothing matches. The sentinel
  was indistinguishable from a real index in arithmetic, and the interpreted and compiled paths had
  drifted to disagree about it — one answered `-1`, the other `null`.
- **`concat` is strings only.** It had quietly been four operations behind one name, dispatching on
  argument type and silently adding numbers. Use **`arrayConcat`** for arrays.

**New functions** — `arrayConcat`, `parseIntOr`, `parseDateOr`, `conditional`. The first two fill a
real gap: `parseInt` throws and a thrown error cannot be caught in UTL-X, so for a column that is
mostly numeric with the occasional `"N/A"` the fallback has to be part of the call. `conditional`
replaces a registration of `if` that was never reachable, since `if` is a keyword the parser claims.

**The catalogue now describes the library.** Of the callable names, 36 worked but were undocumented,
11 were documented but uncallable, 9 were documented twice and 1 was unparseable. `utlx functions`
and the library it describes are now the same list, held together by a test.

**A transformation body produces one value.** Two adjacent top-level expressions were accepted and
all but the last silently discarded — so `5-3` answered `-3`, because a hyphen is an identifier
character and that is two expressions rather than subtraction. It is now a parse error naming the
fix. Spaced `5 - 3` is unaffected.

**XML attributes on text-only elements.** `$input.order.line.@id` returned `null` in the engine
while returning the attribute from the CLI — an element carrying both text and attributes lost its
attributes on the compiled execution paths.

**Tooling.** Every surface now reads its version from the jar manifest instead of restating it, with
a build check that fails on a reintroduction. The CLI and engine are also published as runnable fat
jars for environments where a native binary is impractical.

### What's in 1.3.1

- **B27 fix — XML comments crashed the parser:** an XML document with a comment (or processing instruction / DOCTYPE) in the **prolog** (before the root element) or **epilog** (after it) failed to parse with `Invalid name start: !`. The core XML→UDM parser now skips document-level "misc" content (comments, PIs, DOCTYPE) around the root, matching the XML spec. A truncated `<?xml` declaration now yields a clean error instead of a raw exception. Patch release — no API or behavior changes beyond the fix.

### What's in 1.3.0

- **Breaking — package namespace migration:** every package moved from `org.apache.utlx.*` to **`com.glomidco.utlx.*`**, and the published Maven coordinates changed to `group = "com.glomidco.utlx"`. `org.apache.*` is the Apache Software Foundation's reverse-DNS namespace and UTL-X is not an ASF project, so the code now lives under a domain the project controls.
- **Consumer migration:** if you depend on UTL-X as a library, find/replace `org.apache.utlx` → `com.glomidco.utlx` in your imports and set your Maven/Gradle dependency `groupId` to `com.glomidco.utlx`. Genuine Apache dependencies (Avro, XML Security, …) are unaffected. No functional or API changes — **names only**.

### What's in 1.2.2

- **B25 fix:** stdlib functions (e.g. `parseNumber`) failed on the **native binary** when called inside `map`/`filter`/`reduce` — higher-order builtins now evaluate lambdas on the owning interpreter, so the reflection-free stdlib lookup is reachable everywhere (top-level and inside lambdas); verified on the GraalVM native binary
- Consolidated duplicated interpreter builtins to a single source of truth in the stdlib module (removes the "works at top level, fails in `map`" class of bugs); `round(x, n)` now correctly rounds to *n* decimal places
- **B26 fix:** CLI error handling — errors no longer printed twice, parse failures no longer dump a stack trace, and `transform <script>` with no piped input no longer hangs
- **F20:** new `convert` command — quick, script-free format conversion (`utlx convert -i data.xml -o data.json`, or `cat data.csv | utlx convert --to yaml`)

### What's in 1.0.1

- **UTL-X CLI** (`utlx`) — format-agnostic transformation engine with 650+ stdlib functions
- Identity mode: instant format conversion (`cat data.xml | utlx`)
- **Tier 1 — Data formats:** XML, JSON, CSV, YAML, OData
- **Tier 2 — Schema/metadata formats:** XSD, JSCH (JSON Schema), Avro, Protobuf, OSCH (OData/EDMX), TSCH (Table Schema)
- Multi-input transformations across different formats
- Strong type system with compile-time checking
- GraalVM native binary support

### Stability

- ✅ Core UTLX 1.0 - Uniform Transformation Language Extended: **Stable**
- ✅ UDM - Universal Data Model: **Stable**
- ✅ USDL 1.0 - Uniform Schema Definition Language: **Stable**
- ✅ XML support: **Stable**
- ✅ JSON support: **Stable**
- ✅ CSV support: **Stable**
- ✅ YAML support: **Stable**
- ✅ XSD support: **Stable**
- ✅ JSCH (JSON schema) support: **Stable**
- ✅ Avro schema support: **Stable**
- ✅ Protobuf schema (proto3) support: **Stable**
- ✅ utlx CLI: **Stable**
- ✅ utlxe Engine: **Released** (1.4.5)
- 🚧 JavaScript runtime: **In Development**
- 🚧 WASM runtime: **In Development**
- 🚧 VS Code plugin: **In Development**

### Roadmap

| Component | Description | Status |
|-----------|-------------|--------|
| **UTL-X CLI** (`utlx`) | Transformation engine, format conversion, REPL, 650+ stdlib functions | **1.4.5 Released** |
| **UTL-X Engine** (`utlxe`) | Pipeline orchestration for multi-step transformations and bundle execution | **1.4.5 Released** |
| **UTL-X IDE Support** (`utlxd`) | Language Server Protocol daemon for VS Code and IDE integration | In Development |
| **JavaScript Runtime** | Browser/Node.js runtime (~75% stdlib coverage, all major formats) | Future |
| **.NET Runtime** | C#/.NET runtime for Microsoft ecosystem integration | Future |


## License

UTL-X is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**.

### What This Means

- ✅ **Free to use** for any purpose, including commercial
- ✅ **Free to modify** and distribute
- ⚠️ **Source disclosure required** if you offer UTL-X as a network service
- ⚠️ **Modifications must remain open source** (copyleft)

See [LICENSE.md](LICENSE.md) for complete terms.

### Why AGPL-3.0?

We chose AGPL-3.0 to ensure UTL-X remains truly open source:
- Prevents proprietary forks
- Ensures cloud providers share improvements
- Protects against vendor lock-in
- Keeps innovation open and collaborative

**Need different licensing?** Contact [licensing@glomidco.com](mailto:licensing@glomidco.com)

## Project Leadership

**Concept Originator & Project Lead**  
Ir. Marcel A. Grauwen 
- Github: [@grauwen](https://github.com/grauwen)
- Linkedin: https://www.linkedin.com/in/marcelgrauwen/

## Acknowledgments

UTL-X draws inspiration from:
- **XSLT** - Template matching and declarative transformations (25+ years of proven design)
- **DataWeave** - Format abstraction and functional programming approach
- **Haskell** - Type system and functional purity
- **XPath/JSONata** - Path expression syntax
- **jq** - Command line (CLI) JSON processor

Special thanks to the open-source community for inspiration and support.

## Star History

If you find UTL-X useful, please consider [starring the repository](https://github.com/grauwen/utl-x)! ⭐

## Support the Project

- ⭐ **[Star the repository](https://github.com/grauwen/utl-x)** on GitHub
- 📢 **Share** UTL-X with your network
- 📝 **Write** blog posts or tutorials
- 💰 **Sponsor** development: [sponsor@glomidco.com](mailto:sponsor@glomidco.com)

---

**Made with ❤️ by the UTL-X community**

[Website](https://utlx.dev) • [Documentation](https://utlx-lang.org) • [GitHub](https://github.com/grauwen/utl-x) 
